use std::cell::Cell;
use std::sync::Arc;

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::crypto::bytes_match;
use sesame_core::{fill_secret, generate_recovery_kit, unix_timestamp};
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{rotate_entry, verify_package_for_removal};
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::rekey_journal::{Journal, Outcome, Purpose};
use sesame_sync::request::KeyPackageV3;
use sesame_sync::wire::{
    ActivateBody, PackageBody, RemoveBody, MAX_RESPONSE_BYTES, PATH_ACTIVATE, PATH_DEVICES_ROTATE,
    PATH_KEY_PACKAGE,
};
use zeroize::{Zeroize, Zeroizing};

use crate::error::MobileError;
use crate::password::password_text;
use crate::presence::verify_master_password;
use crate::session::VaultSession;
use crate::sync::conflict::session_epoch;
use crate::sync::files::{self, journal_path, remove_journal};
use crate::sync::join::{install_adopted_vault, recovery_for};
use crate::sync::leave::survivor_packages;
use crate::sync::link::connect;
use crate::sync::protector::{require_key, KeyUse, ProtectionAdapter};
use crate::sync::sealing::session_key;
use crate::sync::transfer::{
    digest_after_commit, download_before_a_key_change, load_state, refresh_history, run_failure,
    save_state, session_failure, Refreshed,
};
use crate::sync::{Inner, SyncFailure, SyncTakeKeyResult};

fn served_package(
    inner: &Inner,
    client: &crate::sync::http::Call,
) -> Result<KeyPackageV3, SyncFailure> {
    let raw = client
        .get(PATH_KEY_PACKAGE, MAX_RESPONSE_BYTES as i64)
        .map_err(|problem| inner.refused_to_failure(problem))?;
    serde_json::from_slice::<PackageBody>(&raw)
        .map(|body| body.package)
        .map_err(|_| SyncFailure::ServerRefused)
}

fn activate(
    inner: &Inner,
    client: &crate::sync::http::Call,
    identity: &DeviceIdentity,
    package_digest: &str,
) -> Result<(), SyncFailure> {
    let body =
        serde_json::to_vec(&ActivateBody { package_digest }).map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            identity,
            "POST",
            PATH_ACTIVATE,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .map(|_| ())
        .map_err(|problem| inner.refused_to_failure(problem))
}

fn package_for(
    inner: &Inner,
    client: &crate::sync::http::Call,
    identity: &DeviceIdentity,
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> Result<KeyPackageV3, SyncFailure> {
    let epoch = refreshed.update.list.epoch();
    let package = served_package(inner, client)?;
    let sender = refreshed
        .update
        .list
        .member(&package.sender_device_id)
        .ok_or(SyncFailure::ServerRefused)?;
    package
        .verify(&sender.signing_key)
        .map_err(|_| SyncFailure::ServerRefused)?;
    if package.recipient_device_id != identity.device_id
        || package.vault_id != state.vault_id
        || package.vault_epoch != epoch
    {
        return Err(SyncFailure::ServerRefused);
    }
    verify_package_for_removal(&refreshed.update.entries, &package)
        .map_err(|_| SyncFailure::ServerRefused)?;
    Ok(package)
}

fn pending_adoption(
    inner: &Inner,
    session: &VaultSession,
    key: &[u8; 32],
    list: &DeviceList,
    vault_id: &str,
) -> Result<Option<Journal>, SyncFailure> {
    let path = journal_path(&inner.dir);
    if !sesame_sync::rekey_journal::is_pending(&path) {
        return Ok(None);
    }
    require_key(&inner.dir, &inner.protector, KeyUse::Read)?;
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    let Ok(journal) = Journal::load_sealed_with(&path, &adapter, key) else {
        remove_journal(&inner.dir)?;
        return Ok(None);
    };
    let usable = brings_a_new_kit(&journal)
        && journal.vault_id == vault_id
        && journal.recovery.is_some()
        && journal.outcome(list) == Outcome::Adopt;
    if usable {
        return Ok(Some(journal));
    }
    if !kit_waits_in_the_vault(session, &journal) {
        remove_journal(&inner.dir)?;
    }
    Ok(None)
}

fn brings_a_new_kit(journal: &Journal) -> bool {
    journal.purpose != Purpose::Join && journal.recovery_kit().is_some()
}

fn kit_mark(journal: &Journal) -> &str {
    journal
        .package_digest
        .as_deref()
        .unwrap_or(&journal.entry_digest)
}

fn kit_waits_in_the_vault(session: &VaultSession, journal: &Journal) -> bool {
    brings_a_new_kit(journal) && vault_holds_key(session, journal.key()).unwrap_or(true)
}

pub(crate) fn vault_holds_key(session: &VaultSession, key: &[u8; 32]) -> Result<bool, SyncFailure> {
    session
        .with_core(|core| {
            core.vault_ref()?
                .expose_vault_key(|current| Ok(bytes_match(current, key)))
                .map_err(|_| MobileError::Internal)
        })
        .map_err(session_failure)
}

fn journal_holding_a_kit(inner: &Inner, key: &[u8; 32]) -> Result<Option<Journal>, SyncFailure> {
    let path = journal_path(&inner.dir);
    if !sesame_sync::rekey_journal::is_pending(&path) {
        return Ok(None);
    }
    match require_key(&inner.dir, &inner.protector, KeyUse::Read) {
        Ok(()) => {}
        Err(SyncFailure::IdentityLost) => return Ok(None),
        Err(other) => return Err(other),
    }
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    Ok(Journal::load_sealed_with(&path, &adapter, key)
        .ok()
        .filter(brings_a_new_kit))
}

fn journal_kit_in_the_vault(
    inner: &Inner,
    session: &VaultSession,
) -> Result<Option<Journal>, SyncFailure> {
    let key = session_key(session)?;
    match journal_holding_a_kit(inner, &key)? {
        Some(journal) if vault_holds_key(session, journal.key())? => Ok(Some(journal)),
        _ => Ok(None),
    }
}

fn join_kit_in_the_vault(
    inner: &Inner,
    session: &VaultSession,
) -> Result<Option<(Zeroizing<String>, u64)>, SyncFailure> {
    let key = session_key(session)?;
    match crate::sync::join_kit::load(inner, &key) {
        Some((kit, epoch)) if crate::sync::join::vault_opens_with_kit(session, &kit)? => {
            Ok(Some((kit, epoch)))
        }
        _ => Ok(None),
    }
}

pub(crate) fn pending_recovery_kit(
    inner: &Inner,
    session: &VaultSession,
) -> Result<Option<SyncTakeKeyResult>, SyncFailure> {
    if let Some(journal) = journal_kit_in_the_vault(inner, session)? {
        let recovery_kit = journal.recovery_kit().ok_or(SyncFailure::Internal)?;
        return Ok(Some(SyncTakeKeyResult {
            recovery_kit,
            vault_epoch: journal.epoch_after,
        }));
    }
    if let Some((kit, epoch)) = join_kit_in_the_vault(inner, session)? {
        return Ok(Some(SyncTakeKeyResult {
            recovery_kit: kit.to_string(),
            vault_epoch: epoch,
        }));
    }
    clear_marks_the_vault_disproves(inner, session)?;
    Ok(None)
}

fn clear_marks_the_vault_disproves(
    inner: &Inner,
    session: &VaultSession,
) -> Result<(), SyncFailure> {
    let _marks = match inner.kit_marks.try_lock() {
        Ok(marks) => marks,
        Err(std::sync::TryLockError::Poisoned(poisoned)) => poisoned.into_inner(),
        Err(std::sync::TryLockError::WouldBlock) => return Ok(()),
    };
    if journal_kit_in_the_vault(inner, session)?.is_some()
        || join_kit_in_the_vault(inner, session)?.is_some()
    {
        return Ok(());
    }
    if journal_holding_a_kit(inner, &*session_key(session)?)?.is_some() {
        files::clear_kit_written(&inner.dir)?;
    }
    crate::sync::join_kit::unmark_written(inner)
}

pub(crate) fn acknowledge_recovery_kit(
    inner: &Inner,
    session: &VaultSession,
) -> Result<(), SyncFailure> {
    let journal_held = journal_holding_a_kit(inner, &*session_key(session)?)?.is_some();
    let journal_ready = journal_kit_in_the_vault(inner, session)?.is_some();
    let join_ready = join_kit_in_the_vault(inner, session)?.is_some();
    if journal_held && !journal_ready && !join_ready {
        return Err(SyncFailure::KeyChangeUnfinished);
    }
    if journal_ready {
        remove_journal(&inner.dir)?;
    }
    if join_ready || journal_ready {
        crate::sync::join_kit::forget(&inner.dir)?;
    }
    Ok(())
}

pub(crate) fn adoption_applied(inner: &Inner, key: &[u8; 32], activated_epoch: u64) -> bool {
    matches!(
        journal_holding_a_kit(inner, key),
        Ok(Some(journal)) if journal.epoch_after <= activated_epoch
    )
}

pub(crate) fn refuse_while_kit_unseen(inner: &Inner) -> Result<(), SyncFailure> {
    if crate::sync::join_kit::is_written(inner) {
        return Err(SyncFailure::KeyChangeUnfinished);
    }
    crate::sync::join_kit::forget_unwritten(inner)?;
    let path = journal_path(&inner.dir);
    if !sesame_sync::rekey_journal::is_pending(&path) {
        return Ok(());
    }
    match require_key(&inner.dir, &inner.protector, KeyUse::Read) {
        Ok(()) => {}
        Err(SyncFailure::IdentityLost) => return Ok(()),
        Err(other) => return Err(other),
    }
    match journal_facts(&path) {
        Some(facts) if facts.kit_is_in_the_vault_file(inner) => {
            Err(SyncFailure::KeyChangeUnfinished)
        }
        _ => Ok(()),
    }
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct JournalFacts {
    #[serde(default)]
    purpose: Option<String>,
    entry_digest: String,
    #[serde(default)]
    package_digest: Option<String>,
}

impl JournalFacts {
    fn kit_is_in_the_vault_file(&self, inner: &Inner) -> bool {
        self.purpose.as_deref() != Some("join")
            && files::kit_written(
                &inner.dir,
                self.package_digest.as_deref().unwrap_or(&self.entry_digest),
            )
    }
}

fn journal_facts(path: &std::path::Path) -> Option<JournalFacts> {
    const MAX_JOURNAL_BYTES: u64 = 64 * 1024;
    let metadata = std::fs::symlink_metadata(path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_JOURNAL_BYTES {
        return None;
    }
    serde_json::from_slice(&std::fs::read(path).ok()?).ok()
}

pub(crate) fn save_journal(
    inner: &Inner,
    journal: &Journal,
    session_key: &[u8; 32],
) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    journal
        .save_sealed_with(&journal_path(&inner.dir), &adapter, session_key)
        .map_err(|_| SyncFailure::StorageFailed)
}

fn opened_key(
    identity: &DeviceIdentity,
    package: &KeyPackageV3,
) -> Result<Zeroizing<[u8; 32]>, SyncFailure> {
    let sealed = URL_SAFE_NO_PAD
        .decode(&package.ciphertext)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let mut opened = identity
        .open_key_package(&sealed, &package.vault_id, package.vault_epoch)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let key: Result<[u8; 32], _> = opened.as_slice().try_into();
    opened.zeroize();
    key.map(Zeroizing::new)
        .map_err(|_| SyncFailure::ServerRefused)
}

fn verified_epoch(
    session: &VaultSession,
    vault_id: &str,
    secret: &str,
) -> Result<u64, SyncFailure> {
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
            if payload.vault_id.as_deref() != Some(vault_id) {
                return Err(MobileError::SyncStale);
            }
            drop(payload);
            if !verify_master_password(vault, secret)? {
                return Err(MobileError::PasswordIncorrect);
            }
            Ok(core.sync_epoch())
        })
        .map_err(session_failure)
}

fn kept_digest(
    inner: &Inner,
    session: &VaultSession,
    state: &sesame_sync::state::SyncState,
    expected_epoch: u64,
) -> Result<Option<String>, SyncFailure> {
    session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            let vault = core.vault_mut_for_sync()?;
            let payload = (*vault.open_payload().map_err(|_| MobileError::Internal)?).clone();
            crate::sync::upgrade::recall(inner, vault);
            let changed = crate::sync::upgrade::vault_has_local_changes(state, vault)
                .map_err(|_| MobileError::Internal)?;
            if changed {
                Ok(None)
            } else {
                digest_after_commit(&payload)
                    .map(Some)
                    .map_err(|_| MobileError::Internal)
            }
        })
        .map_err(session_failure)
}

fn prepare_adoption(
    inner: &Inner,
    session: &VaultSession,
    state: &sesame_sync::state::SyncState,
    list: &DeviceList,
    package: &KeyPackageV3,
    key: &[u8; 32],
    expected_epoch: u64,
) -> Result<Journal, SyncFailure> {
    let session_key = session_key(session)?;
    let kept = kept_digest(inner, session, state, expected_epoch)?;
    let kit = Zeroizing::new(generate_recovery_kit().map_err(|_| SyncFailure::Internal)?);
    let recovery = recovery_for(key, &kit).map_err(|_| SyncFailure::Internal)?;
    let journal = Journal::for_adoption(
        package,
        list,
        key,
        recovery,
        kit.to_string(),
        kept.as_deref(),
        unix_timestamp(),
    )
    .map_err(|_| SyncFailure::Internal)?;
    save_journal(inner, &journal, &session_key)?;
    Ok(journal)
}

fn install_journal_key(
    inner: &Inner,
    session: &VaultSession,
    journal: &Journal,
    secret: &str,
    expected_epoch: u64,
    rewriting: &Cell<bool>,
) -> Result<(), SyncFailure> {
    let key = journal.key();
    let recovery = journal.recovery.clone().ok_or(SyncFailure::Internal)?;
    session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            let installed = {
                let vault = core.vault_mut_for_sync()?;
                let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
                if payload.vault_id.as_deref() != Some(journal.vault_id.as_str()) {
                    return Err(MobileError::SyncStale);
                }
                let current = Zeroizing::new(
                    vault
                        .expose_vault_key(|current| Ok(*current))
                        .map_err(|_| MobileError::Internal)?,
                );
                if *current == *key {
                    false
                } else {
                    let payload = (*payload).clone();
                    crate::sync::reseal::finish(inner, vault);
                    crate::sync::reseal::remember(inner, &current, key)
                        .map_err(|_| MobileError::StorageFailed)?;
                    crate::sync::sealing::add_identity_seal(inner, &current, key)
                        .map_err(|_| MobileError::StorageFailed)?;
                    rewriting.set(true);
                    install_adopted_vault(vault, key, payload, secret, recovery)?;
                    crate::sync::sealing::keep_identity_seal(inner, key);
                    crate::sync::reseal::finish(inner, vault);
                    true
                }
            };
            if installed {
                core.finish_sync_adoption(expected_epoch)?;
            }
            Ok(())
        })
        .map_err(session_failure)
}

fn replace_departed_key(
    inner: &Inner,
    client: &crate::sync::http::Call,
    session: &VaultSession,
    identity: &DeviceIdentity,
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
    expected_epoch: u64,
) -> Result<(Journal, DeviceListEntry), SyncFailure> {
    let list = &refreshed.update.list;
    if refreshed.server.activated_epoch < list.epoch() {
        let departed = served_package(inner, client)?;
        activate(inner, client, identity, &departed.digest())?;
    }
    let mut key = Zeroizing::new([0u8; 32]);
    fill_secret(&mut *key).map_err(|_| SyncFailure::Internal)?;
    let kit = Zeroizing::new(generate_recovery_kit().map_err(|_| SyncFailure::Internal)?);
    let recovery = recovery_for(&key, &kit).map_err(|_| SyncFailure::Internal)?;
    let entry = rotate_entry(identity, list).map_err(|_| SyncFailure::ServerRefused)?;
    let packages = survivor_packages(
        identity,
        list,
        &state.vault_id,
        &key,
        entry.epoch_after,
        &entry.digest(),
    )?;
    let mut journal = Journal::new(&entry, list.head_digest(), &key, recovery, unix_timestamp())
        .with_unseen_kit(Some(kit.as_str()));
    journal.prospective_payload_digest = kept_digest(inner, session, state, expected_epoch)?;
    save_journal(inner, &journal, &*session_key(session)?)?;
    let body = serde_json::to_vec(&RemoveBody {
        entry: &entry,
        packages: &packages,
    })
    .map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            identity,
            "POST",
            PATH_DEVICES_ROTATE,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(|problem| inner.refused_to_failure(problem))?;
    Ok((journal, entry))
}

pub(crate) fn take_new_key(
    inner: &Inner,
    session: &VaultSession,
    master_password: &[u8],
) -> Result<SyncTakeKeyResult, SyncFailure> {
    let secret = password_text(master_password).map_err(|_| SyncFailure::InvalidInput)?;
    let session_key = session_key(session)?;
    let mut state = load_state(inner)
        .map_err(run_failure)?
        .ok_or(SyncFailure::NotEnrolled)?;
    let identity = match crate::sync::sealing::checked_identity(inner, &session_key, &state)? {
        Some(identity) => identity,
        None => return Err(SyncFailure::IdentityLost),
    };
    let client = connect(inner)?;
    let refreshed = refresh_history(&client, &state).map_err(run_failure)?;
    if refreshed.server.device_state != "approved" {
        return Err(SyncFailure::IdentityLost);
    }
    let list = &refreshed.update.list;
    let epoch = list.epoch();
    let mut expected_epoch = verified_epoch(session, &state.vault_id, secret)?;
    let mut entries = refreshed.update.entries.clone();
    let journal = match pending_adoption(inner, session, &session_key, list, &state.vault_id)? {
        Some(journal) => journal,
        None if journal_kit_in_the_vault(inner, session)?.is_some() => {
            return Err(SyncFailure::KeyChangeUnfinished);
        }
        None if list.key_maker_left() => {
            if state.is_at_epoch_of(list) {
                download_before_a_key_change(inner, &client, session, &mut state, &refreshed)
                    .map_err(run_failure)?;
                expected_epoch = session_epoch(session)?;
            }
            let (journal, entry) = replace_departed_key(
                inner,
                &client,
                session,
                &identity,
                &state,
                &refreshed,
                expected_epoch,
            )?;
            entries.push(entry);
            journal
        }
        None => {
            if state.activated_epoch >= epoch {
                return Err(SyncFailure::ServerRefused);
            }
            let package = package_for(inner, &client, &identity, &state, &refreshed)?;
            let key = opened_key(&identity, &package)?;
            prepare_adoption(inner, session, &state, list, &package, &key, expected_epoch)?
        }
    };
    if let Some(package_digest) = journal.package_digest.as_deref() {
        if refreshed.server.activated_epoch < journal.epoch_after {
            activate(inner, &client, &identity, package_digest)?;
        }
    }
    let _marks = inner
        .kit_marks
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    files::mark_kit_written(inner, kit_mark(&journal))?;
    let rewriting = Cell::new(false);
    if let Err(failure) =
        install_journal_key(inner, session, &journal, secret, expected_epoch, &rewriting)
    {
        let untouched =
            !rewriting.get() || matches!(vault_holds_key(session, journal.key()), Ok(false));
        if untouched {
            let _ = files::clear_kit_written(&inner.dir);
        }
        return Err(failure);
    }
    let _ = crate::sync::join_kit::forget(&inner.dir);
    crate::sync::key_check::record(inner, &journal.vault_id, journal.epoch_after, journal.key())?;
    state.entries = entries;
    state.activated_epoch = journal.epoch_after;
    if let [_, Some(digest)] = journal.adoption_digests() {
        state.payload_digest = digest.to_string();
    }
    save_state(inner, &state).map_err(run_failure)?;
    let recovery_kit = journal.recovery_kit().ok_or(SyncFailure::Internal)?;
    Ok(SyncTakeKeyResult {
        recovery_kit,
        vault_epoch: journal.epoch_after,
    })
}
