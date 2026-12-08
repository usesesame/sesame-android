use std::cell::Cell;
use std::sync::Arc;
use std::time::{Duration, Instant};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::crypto::{
    bytes_match, decrypt_bytes, default_kdf_params, derive_key, encrypt_bytes,
    master_password_kdf_params,
};
use sesame_core::loader::VaultLoader;
use sesame_core::types::{CipherBlob, VaultPayload};
use sesame_core::{
    commit_payload_change_without_previous, generate_recovery_kit, UnlockedVault, VaultKey,
    RECOVERY_WRAP_AAD, WRAP_AAD,
};
use sesame_sync::engine::{verify_server_view, ServerView};
use sesame_sync::flow::{apply_join_package, join_action, new_join_state, JoinAction};
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::key_change::PreparedRecovery;
use sesame_sync::pairing::{package_key_commitment, ApproverIdentity, NewDeviceIdentity};
use sesame_sync::pake::Offer;
use sesame_sync::rekey_journal::{Journal, Purpose};
use sesame_sync::request::KeyPackageV3;
use sesame_sync::state::SyncState;
use sesame_sync::wire::{
    pairing_cancel_path, BeginPairingBody, MessageBody, PackageBody, PairingStatus, StateView,
    MAX_RESPONSE_BYTES, PATH_ACTIVATE, PATH_DEVICE_LIST, PATH_KEY_PACKAGE, PATH_PAIRINGS,
    PATH_PAIRING_CONFIRM, PATH_PAIRING_MINE, PATH_SNAPSHOT, PATH_STATE,
};
use zeroize::{Zeroize, Zeroizing};

use crate::error::MobileError;
use crate::password::password_text;
use crate::presence::verify_master_password;
use crate::session::VaultSession;
use crate::sync::http::{Call, CallProblem};
use crate::sync::link::{connect, validate_device_name};
use crate::sync::protector::{load_identity, require_key, KeyUse, ProtectionAdapter};
use crate::sync::transfer::digest_after_commit;
use crate::sync::{files, Inner, SyncFailure, SyncJoinStatus};

const PAIRING_WINDOW: Duration = Duration::from_secs(10 * 60);
const APPROVAL_WAIT: Duration = Duration::from_secs(2 * 60);
const POLL: Duration = Duration::from_secs(3);
const MAX_BACKOFF: Duration = Duration::from_secs(60);

fn failure(inner: &Inner, problem: CallProblem) -> SyncFailure {
    inner.refused_to_failure(problem)
}

fn cancelled(inner: &Inner) -> Result<(), SyncFailure> {
    if inner.join_cancel.load(std::sync::atomic::Ordering::SeqCst) {
        return Err(SyncFailure::Cancelled);
    }
    Ok(())
}

fn wait(inner: &Inner, duration: Duration) -> Result<(), SyncFailure> {
    cancelled(inner)?;
    inner.pause.pause(duration);
    cancelled(inner)
}

fn backoff(inner: &Inner, seconds: u64) -> Result<(), SyncFailure> {
    let requested = Duration::from_secs(seconds).min(MAX_BACKOFF);
    wait(inner, requested.max(POLL))
}

fn parse<T: serde::de::DeserializeOwned>(bytes: &[u8]) -> Result<T, SyncFailure> {
    serde_json::from_slice(bytes).map_err(|_| SyncFailure::ServerRefused)
}

fn read_join_state(inner: &Inner) -> Result<Option<SyncState>, SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Read)?;
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    Ok(sesame_sync::state::read_protected_with(
        &files::state_path(&inner.dir),
        &adapter,
    ))
}

fn save_state(inner: &Inner, state: &SyncState) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    sesame_sync::state::write_protected_with(&files::state_path(&inner.dir), state, &adapter)
        .map_err(|_| SyncFailure::StorageFailed)
}

fn check_available(client: &Call) -> Result<(), SyncFailure> {
    match client.get(PATH_STATE, MAX_RESPONSE_BYTES as i64) {
        Ok(bytes) => {
            let _: StateView = parse(&bytes)?;
            Ok(())
        }
        Err(CallProblem::Removed) => Ok(()),
        Err(CallProblem::NotFound) => Err(SyncFailure::NotEnrolled),
        Err(CallProblem::TryLater(_)) => Err(SyncFailure::TryLater),
        Err(problem) => Err(SyncFailure::from_message(problem.message())),
    }
}

pub(crate) fn verify_password(
    session: &VaultSession,
    master_password: &[u8],
) -> Result<(), SyncFailure> {
    let secret = password_text(master_password).map_err(|_| SyncFailure::InvalidInput)?;
    let verified = session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            verify_master_password(vault, secret)
        })
        .map_err(|error| match error {
            MobileError::Locked => SyncFailure::Locked,
            MobileError::Internal => SyncFailure::Internal,
            _ => SyncFailure::InvalidInput,
        })?;
    if verified {
        Ok(())
    } else {
        Err(SyncFailure::InvalidInput)
    }
}

const MAX_KEPT_KIT_BYTES: usize = 256;

#[derive(Clone, Copy)]
struct JoinSecrets<'a> {
    master_password: &'a [u8],
    kept_kit: Option<&'a str>,
}

fn kept_kit_text(kit: &[u8]) -> Result<Zeroizing<String>, SyncFailure> {
    if kit.is_empty() || kit.len() > MAX_KEPT_KIT_BYTES {
        return Err(SyncFailure::InvalidInput);
    }
    let text = std::str::from_utf8(kit).map_err(|_| SyncFailure::InvalidInput)?;
    Ok(Zeroizing::new(text.trim().to_ascii_uppercase()))
}

pub(crate) fn kit_opens_vault(vault: &UnlockedVault, kit: &str) -> Result<bool, MobileError> {
    if !vault.setup_complete {
        return Ok(false);
    }
    let (Some(recovery_kdf), Some(recovery_wrap)) =
        (vault.recovery_kdf.as_ref(), vault.recovery_wrap.as_ref())
    else {
        return Ok(false);
    };
    let wrapping =
        Zeroizing::new(derive_key(kit, recovery_kdf).map_err(|_| MobileError::Internal)?);
    let Ok(recovered) = decrypt_bytes(&wrapping, recovery_wrap, RECOVERY_WRAP_AAD) else {
        return Ok(false);
    };
    let recovered = Zeroizing::new(recovered);
    vault
        .expose_vault_key(|key| Ok(bytes_match(recovered.as_slice(), key)))
        .map_err(|_| MobileError::Internal)
}

fn verify_kept_kit(session: &VaultSession, kit: &str) -> Result<(), SyncFailure> {
    let opens = session
        .with_core(|core| kit_opens_vault(core.vault_ref()?, kit))
        .map_err(|error| match error {
            MobileError::Locked => SyncFailure::Locked,
            _ => SyncFailure::Internal,
        })?;
    if opens {
        Ok(())
    } else {
        Err(SyncFailure::InvalidInput)
    }
}

fn begin_pairing(
    inner: &Inner,
    client: &Call,
    identity: &DeviceIdentity,
    offer: &Offer,
) -> Result<(), SyncFailure> {
    let signing_key = URL_SAFE_NO_PAD.encode(identity.signing_public_key());
    let package_key = URL_SAFE_NO_PAD.encode(identity.package_public_key());
    let body = serde_json::to_vec(&BeginPairingBody {
        device_id: &identity.device_id,
        signing_key: &signing_key,
        package_key: &package_key,
        message: &URL_SAFE_NO_PAD.encode(&offer.message),
    })
    .map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            identity,
            "POST",
            PATH_PAIRINGS,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(|problem| failure(inner, problem))?;
    Ok(())
}

fn poll_answer(inner: &Inner, client: &Call) -> Result<Vec<u8>, SyncFailure> {
    let started = Instant::now();
    loop {
        cancelled(inner)?;
        let status = match client.get(PATH_PAIRING_MINE, MAX_RESPONSE_BYTES as i64) {
            Ok(bytes) => parse::<PairingStatus>(&bytes)?,
            Err(CallProblem::TryLater(seconds)) => {
                backoff(inner, seconds)?;
                continue;
            }
            Err(problem) => return Err(failure(inner, problem)),
        };
        if status.state == "answered" {
            if let Some(answer) = status.answer {
                return URL_SAFE_NO_PAD
                    .decode(answer)
                    .map_err(|_| SyncFailure::ServerRefused);
            }
        }
        if started.elapsed() >= PAIRING_WINDOW {
            return Err(SyncFailure::ServerRefused);
        }
        wait(inner, POLL)?;
    }
}

fn confirm_pairing(
    inner: &Inner,
    client: &Call,
    identity: &DeviceIdentity,
    confirmation: &[u8],
) -> Result<(), SyncFailure> {
    let body = serde_json::to_vec(&MessageBody {
        message: &URL_SAFE_NO_PAD.encode(confirmation),
    })
    .map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            identity,
            "POST",
            PATH_PAIRING_CONFIRM,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(|problem| failure(inner, problem))?;
    Ok(())
}

fn wait_for_package(
    inner: &Inner,
    session: &VaultSession,
    client: &Call,
    identity: &DeviceIdentity,
    pending: &SyncState,
) -> Result<KeyPackageV3, SyncFailure> {
    let started = Instant::now();
    loop {
        cancelled(inner)?;
        match client.get(PATH_KEY_PACKAGE, MAX_RESPONSE_BYTES as i64) {
            Ok(bytes) => {
                let body: PackageBody = parse(&bytes)?;
                return Ok(body.package);
            }
            Err(CallProblem::NotActivated)
            | Err(CallProblem::NotFound)
            | Err(CallProblem::Removed) => {
                let status_bytes = client
                    .get(PATH_PAIRING_MINE, MAX_RESPONSE_BYTES as i64)
                    .map_err(|problem| failure(inner, problem))?;
                let status: PairingStatus = parse(&status_bytes)?;
                match join_action(pending, &status).map_err(|_| SyncFailure::ServerRefused)? {
                    JoinAction::Confirm { confirmation } => {
                        require_unlocked(session)?;
                        confirm_pairing(inner, client, identity, &confirmation)?;
                    }
                    JoinAction::WaitForKeyPackage => {}
                    JoinAction::WaitForAnswer => return Err(SyncFailure::ServerRefused),
                }
            }
            Err(CallProblem::TryLater(seconds)) => {
                backoff(inner, seconds)?;
                continue;
            }
            Err(problem) => return Err(failure(inner, problem)),
        }
        if started.elapsed() >= APPROVAL_WAIT {
            return Err(SyncFailure::ServerRefused);
        }
        wait(inner, POLL)?;
    }
}

fn require_unlocked(session: &VaultSession) -> Result<(), SyncFailure> {
    let locked = session
        .with_core(|core| Ok(core.is_locked()))
        .map_err(|_| SyncFailure::Locked)?;
    if locked {
        Err(SyncFailure::Locked)
    } else {
        Ok(())
    }
}

fn keep_phone_vault(session: &VaultSession, expected_epoch: u64) -> Result<String, SyncFailure> {
    session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            crate::backups::keep_verified_safety_copy(
                core.vault_ref()?,
                crate::backups::JOIN_SAFETY_REASON,
            )
        })
        .map_err(|error| match error {
            MobileError::SyncStale => SyncFailure::VaultChanged,
            MobileError::Locked => SyncFailure::Locked,
            _ => SyncFailure::StorageFailed,
        })
}

struct JoinKit {
    text: Zeroizing<String>,
    recovery: PreparedRecovery,
    remembered: bool,
}

fn kit_for_join(
    inner: &Inner,
    key: &[u8; 32],
    session_key: &[u8; 32],
    epoch: u64,
    kept_kit: Option<&str>,
) -> Result<JoinKit, SyncFailure> {
    if let Some(kept) = kept_kit {
        let recovery = recovery_for(key, kept).map_err(|_| SyncFailure::Internal)?;
        return Ok(JoinKit {
            text: Zeroizing::new(kept.to_string()),
            recovery,
            remembered: false,
        });
    }
    let text = match crate::sync::join_kit::load(inner, session_key) {
        Some((text, _)) => text,
        None => Zeroizing::new(generate_recovery_kit().map_err(|_| SyncFailure::Internal)?),
    };
    let recovery = recovery_for(key, &text).map_err(|_| SyncFailure::Internal)?;
    crate::sync::join_kit::remember(inner, &text, epoch, &[session_key, key])?;
    Ok(JoinKit {
        text,
        recovery,
        remembered: true,
    })
}

pub(crate) fn vault_opens_with_kit(session: &VaultSession, kit: &str) -> Result<bool, SyncFailure> {
    session
        .with_core(|core| kit_opens_vault(core.vault_ref()?, kit))
        .map_err(|error| match error {
            MobileError::Locked => SyncFailure::Locked,
            _ => SyncFailure::StorageFailed,
        })
}

fn adopt(
    inner: &Inner,
    session: &VaultSession,
    expected_epoch: u64,
    synced: ([u8; 32], VaultPayload),
    secrets: JoinSecrets<'_>,
    plan: &JoinKit,
    rewriting: &Cell<bool>,
) -> Result<Option<String>, SyncFailure> {
    let kept_kit = secrets.kept_kit;
    let secret = password_text(secrets.master_password).map_err(|_| SyncFailure::InvalidInput)?;
    let (mut key, payload) = synced;
    let result = session.with_core(|core| {
        core.require_sync_epoch(expected_epoch)?;
        let vault = core.vault_mut_for_sync()?;
        if !verify_master_password(vault, secret)? {
            return Err(MobileError::PasswordIncorrect);
        }
        if let Some(kit) = kept_kit {
            if !kit_opens_vault(vault, kit)? {
                return Err(MobileError::WrongRecoveryKit);
            }
        }
        let current = crate::sync::sealing::key_of(vault)?;
        crate::sync::sealing::add_identity_seal(inner, &current, &key)
            .map_err(|_| MobileError::StorageFailed)?;
        rewriting.set(true);
        install_adopted_vault(vault, key, payload, secret, plan.recovery.clone())?;
        crate::sync::sealing::keep_identity_seal(inner, &key);
        crate::sync::join_kit::keep_seal_for(inner, &key);
        core.finish_sync_adoption(expected_epoch)?;
        Ok(kept_kit.is_none().then(|| plan.text.to_string()))
    });
    key.zeroize();
    result.map_err(|error| match error {
        MobileError::SyncStale => SyncFailure::VaultChanged,
        MobileError::Locked => SyncFailure::Locked,
        MobileError::PasswordIncorrect | MobileError::WrongRecoveryKit => SyncFailure::InvalidInput,
        MobileError::StorageFailed => SyncFailure::StorageFailed,
        _ => SyncFailure::ServerRefused,
    })
}

pub(crate) fn recovery_for(key: &[u8; 32], kit: &str) -> Result<PreparedRecovery, MobileError> {
    let kdf = default_kdf_params();
    let recovery_key = Zeroizing::new(derive_key(kit, &kdf).map_err(|_| MobileError::Internal)?);
    let wrap =
        encrypt_bytes(&recovery_key, key, RECOVERY_WRAP_AAD).map_err(|_| MobileError::Internal)?;
    Ok(PreparedRecovery { wrap, kdf })
}

pub(crate) fn install_adopted_vault(
    vault: &mut UnlockedVault,
    key: [u8; 32],
    payload: VaultPayload,
    secret: &str,
    recovery: PreparedRecovery,
) -> Result<(), MobileError> {
    let kdf = master_password_kdf_params();
    let wrapping =
        zeroize::Zeroizing::new(derive_key(secret, &kdf).map_err(|_| MobileError::Internal)?);
    let key_wrap = encrypt_bytes(&wrapping, &key, WRAP_AAD).map_err(|_| MobileError::Internal)?;
    let PreparedRecovery {
        wrap: recovery_wrap,
        kdf: recovery_kdf,
    } = recovery;
    let protected = VaultKey::new(key).map_err(|_| MobileError::Internal)?;
    let stale_hello = vault.hello_wrap.take();
    let previous = (
        std::mem::replace(&mut vault.kdf, kdf),
        std::mem::replace(&mut vault.key_wrap, key_wrap),
        vault.recovery_kdf.replace(recovery_kdf),
        vault.recovery_wrap.replace(recovery_wrap),
        vault.pin_wrap.take(),
        stale_hello,
        vault.replace_vault_key(protected),
    );
    if commit_payload_change_without_previous(vault, payload).is_err() {
        vault.kdf = previous.0;
        vault.key_wrap = previous.1;
        vault.recovery_kdf = previous.2;
        vault.recovery_wrap = previous.3;
        vault.pin_wrap = previous.4;
        vault.hello_wrap = previous.5;
        vault.replace_vault_key(previous.6);
        return Err(MobileError::StorageFailed);
    }
    drop(previous.5);
    Ok(())
}

struct SyncedVault {
    server: StateView,
    update: sesame_sync::engine::VerifiedUpdate,
    head: sesame_sync::header::Header,
    payload: VaultPayload,
    digest: String,
}

fn fetch_synced_vault(
    inner: &Inner,
    client: &Call,
    pending: &SyncState,
    key: &[u8; 32],
    joined_epoch: u64,
) -> Result<SyncedVault, SyncFailure> {
    let server: StateView = parse(
        &client
            .get(PATH_STATE, MAX_RESPONSE_BYTES as i64)
            .map_err(|problem| failure(inner, problem))?,
    )?;
    if server.vault_epoch > joined_epoch {
        return Err(SyncFailure::JoinOvertaken);
    }
    if server.current_revision == 0 {
        return Err(SyncFailure::ServerRefused);
    }
    let known = pending.entries.len() as u64;
    let entries_after = {
        let raw = client
            .get(
                &format!("{PATH_DEVICE_LIST}?after={known}"),
                MAX_RESPONSE_BYTES as i64,
            )
            .map_err(|problem| failure(inner, problem))?;
        let view: sesame_sync::wire::Entries = parse(&raw)?;
        view.entries
    };
    let after = server.current_revision.saturating_sub(1);
    let mut headers = Vec::new();
    let mut cursor = after;
    loop {
        let raw = client
            .get(
                &sesame_sync::wire::headers_path(cursor),
                MAX_RESPONSE_BYTES as i64,
            )
            .map_err(|problem| failure(inner, problem))?;
        let page: sesame_sync::wire::Headers = parse(&raw)?;
        let count = page.headers.len();
        if let Some(last) = page.headers.last() {
            cursor = last.header.revision;
        }
        headers.extend(page.headers);
        if headers.len() > sesame_sync::wire::MAX_HEADERS {
            return Err(SyncFailure::Fork);
        }
        if count < sesame_sync::wire::HEADER_PAGE_SIZE {
            break;
        }
    }
    let update = verify_server_view(
        pending,
        &client.instance_key,
        &ServerView {
            entries_after: &entries_after,
            headers: &headers,
            latest_revision: server.current_revision,
        },
    )
    .map_err(|_| SyncFailure::Fork)?;
    if update.list.epoch() > joined_epoch {
        return Err(SyncFailure::JoinOvertaken);
    }
    let head = update.head.clone().ok_or(SyncFailure::ServerRefused)?;
    let snapshot: sesame_sync::wire::ServedSnapshot = parse(
        &client
            .get(PATH_SNAPSHOT, MAX_RESPONSE_BYTES as i64)
            .map_err(|problem| failure(inner, problem))?,
    )?;
    if snapshot.header.digest() != head.digest() {
        return Err(SyncFailure::Fork);
    }
    let ciphertext = URL_SAFE_NO_PAD
        .decode(&snapshot.ciphertext)
        .map_err(|_| SyncFailure::ServerRefused)?;
    head.verify_ciphertext(&ciphertext)
        .map_err(|_| SyncFailure::Fork)?;
    let blob = CipherBlob {
        nonce: head.nonce.clone(),
        ciphertext: snapshot.ciphertext.clone(),
    };
    let authenticated = VaultLoader::open_snapshot(head.version, key, &blob, &head.aad())
        .map_err(|_| SyncFailure::ServerRefused)?;
    let payload = (*authenticated.payload()).clone();
    let digest = digest_after_commit(&payload).map_err(|_| SyncFailure::StorageFailed)?;
    Ok(SyncedVault {
        server,
        update,
        head,
        payload,
        digest,
    })
}

fn record_synced(
    inner: &Inner,
    pending: &mut SyncState,
    identity: &DeviceIdentity,
    synced: &SyncedVault,
    phone_key: &[u8; 32],
) -> Result<(), SyncFailure> {
    pending.entries = synced.update.entries.clone();
    pending.head = synced.update.head.clone();
    pending.payload_digest = synced.digest.clone();
    pending.receipt = synced.update.receipt.clone();
    pending.floor = sesame_sync::engine::floor_for(&pending.entries, &identity.device_id);
    save_state(inner, pending)?;
    crate::sync::sealing::pin_list(inner, phone_key, &synced.update.list)
}

fn complete_join(
    inner: &Inner,
    session: &VaultSession,
    client: &Call,
    identity: &DeviceIdentity,
    mut pending: SyncState,
    package: KeyPackageV3,
    secrets: JoinSecrets<'_>,
) -> Result<SyncJoinStatus, SyncFailure> {
    let entries = {
        let raw = client
            .get(
                &format!("{PATH_DEVICE_LIST}?after=0"),
                MAX_RESPONSE_BYTES as i64,
            )
            .map_err(|problem| failure(inner, problem))?;
        let view: sesame_sync::wire::Entries = parse(&raw)?;
        view.entries
    };
    if !entries.starts_with(&pending.entries) {
        return Err(SyncFailure::Fork);
    }
    apply_join_package(&mut pending, identity, &entries, &package)
        .map_err(|_| SyncFailure::Fork)?;
    let sealed = URL_SAFE_NO_PAD
        .decode(&package.ciphertext)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let approver = pending
        .pending_join
        .clone()
        .ok_or(SyncFailure::NotEnrolled)?;
    let mut opened = identity
        .open_key_package(&sealed, &approver.vault_id, package.vault_epoch)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let key: Result<[u8; 32], _> = opened.as_slice().try_into();
    opened.zeroize();
    let key = Zeroizing::new(key.map_err(|_| SyncFailure::ServerRefused)?);
    let list =
        sesame_sync::devicelist::DeviceList::verify(&entries).map_err(|_| SyncFailure::Fork)?;
    pending.entries = entries;
    #[cfg(test)]
    join_hook("package opened");
    let phone_key = crate::sync::sealing::session_key(session)?;
    let synced = fetch_synced_vault(inner, client, &pending, &key, package.vault_epoch)?;
    record_synced(inner, &mut pending, identity, &synced, &phone_key)?;
    let expected_epoch = session
        .with_core(|core| Ok(core.sync_epoch()))
        .map_err(|_| SyncFailure::Locked)?;
    keep_phone_vault(session, expected_epoch)?;
    let plan = kit_for_join(
        inner,
        &key,
        &phone_key,
        package.vault_epoch,
        secrets.kept_kit,
    )?;
    let journal = Journal::for_join(
        &package,
        &list,
        &key,
        plan.recovery.clone(),
        plan.text.to_string(),
        sesame_core::unix_timestamp(),
    )
    .map_err(|_| SyncFailure::Internal)?;
    crate::sync::key::save_journal(inner, &journal, &phone_key)?;
    #[cfg(test)]
    join_hook("journal saved");
    finish_join(
        inner, session, client, identity, pending, &journal, synced, secrets, plan,
    )
}

#[cfg(test)]
pub(crate) type JoinHook = (&'static str, Box<dyn FnOnce()>);

#[cfg(test)]
thread_local! {
    pub(crate) static JOIN_HOOKS: std::cell::RefCell<Vec<JoinHook>> =
        const { std::cell::RefCell::new(Vec::new()) };
}

#[cfg(test)]
fn join_hook(name: &str) {
    let hook = JOIN_HOOKS.with(|slot| {
        let mut hooks = slot.borrow_mut();
        let position = hooks.iter().position(|(hook, _)| *hook == name)?;
        Some(hooks.remove(position).1)
    });
    if let Some(hook) = hook {
        hook();
    }
}

fn join_journal(
    inner: &Inner,
    phone_key: &[u8; 32],
    pending: &SyncState,
) -> Result<Option<Journal>, SyncFailure> {
    let path = files::journal_path(&inner.dir);
    if !sesame_sync::rekey_journal::is_pending(&path) {
        return Ok(None);
    }
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    match Journal::load_sealed_with(&path, &adapter, phone_key) {
        Ok(journal) if journal.purpose == Purpose::Join && journal.vault_id == pending.vault_id => {
            Ok(Some(journal))
        }
        _ => {
            files::remove_journal(&inner.dir)?;
            Ok(None)
        }
    }
}

fn kit_to_return(
    journal: &Journal,
    secrets: JoinSecrets<'_>,
) -> Result<Option<String>, SyncFailure> {
    let kit = journal.recovery_kit().ok_or(SyncFailure::Internal)?;
    Ok((secrets.kept_kit != Some(kit.as_str())).then_some(kit))
}

fn resume_join(
    inner: &Inner,
    session: &VaultSession,
    client: &Call,
    identity: &DeviceIdentity,
    mut pending: SyncState,
    journal: Journal,
    secrets: JoinSecrets<'_>,
) -> Result<SyncJoinStatus, SyncFailure> {
    let key = Zeroizing::new(journal.key());
    if crate::sync::key::vault_holds_key(session, &key)? {
        let server: StateView = parse(
            &client
                .get(PATH_STATE, MAX_RESPONSE_BYTES as i64)
                .map_err(|problem| failure(inner, problem))?,
        )?;
        if server.activated_epoch < journal.epoch_after {
            activate(inner, client, identity, &journal)?;
        }
        let entry_count = session
            .with_core(|core| Ok(core.open_payload()?.entries.len() as u64))
            .map_err(|_| SyncFailure::Locked)?;
        let revision = pending.head_revision();
        pending.activated_epoch = journal.epoch_after;
        pending.pending_join = None;
        pending.pending_confirmation = None;
        save_state(inner, &pending)?;
        let recovery_kit = kit_to_return(&journal, secrets)?;
        let _ = files::remove_journal(&inner.dir);
        return Ok(SyncJoinStatus {
            entry_count,
            revision,
            recovery_kit,
        });
    }
    let phone_key = crate::sync::sealing::session_key(session)?;
    let synced = fetch_synced_vault(inner, client, &pending, &key, journal.epoch_after)?;
    record_synced(inner, &mut pending, identity, &synced, &phone_key)?;
    let text = Zeroizing::new(journal.recovery_kit().ok_or(SyncFailure::Internal)?);
    let remembered = secrets.kept_kit != Some(text.as_str());
    if remembered {
        crate::sync::join_kit::remember(inner, &text, journal.epoch_after, &[&phone_key, &key])?;
    }
    let plan = JoinKit {
        text,
        recovery: journal.recovery.clone().ok_or(SyncFailure::Internal)?,
        remembered,
    };
    finish_join(
        inner, session, client, identity, pending, &journal, synced, secrets, plan,
    )
}

fn activate(
    inner: &Inner,
    client: &Call,
    identity: &DeviceIdentity,
    journal: &Journal,
) -> Result<(), SyncFailure> {
    let package_digest = journal
        .package_digest
        .as_deref()
        .ok_or(SyncFailure::Internal)?;
    let activation = serde_json::to_vec(&sesame_sync::wire::ActivateBody { package_digest })
        .map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            identity,
            "POST",
            PATH_ACTIVATE,
            Some(activation),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(|problem| failure(inner, problem))?;
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn finish_join(
    inner: &Inner,
    session: &VaultSession,
    client: &Call,
    identity: &DeviceIdentity,
    mut pending: SyncState,
    journal: &Journal,
    synced: SyncedVault,
    secrets: JoinSecrets<'_>,
    plan: JoinKit,
) -> Result<SyncJoinStatus, SyncFailure> {
    let key = Zeroizing::new(journal.key());
    if synced.server.activated_epoch < journal.epoch_after {
        activate(inner, client, identity, journal)?;
    }
    crate::sync::key_check::record(inner, &pending.vault_id, journal.epoch_after, &key)?;
    let expected_epoch = session
        .with_core(|core| Ok(core.sync_epoch()))
        .map_err(|_| SyncFailure::Locked)?;
    let entry_count = synced.payload.entries.len() as u64;
    let revision = synced.head.revision;
    let _marks = inner
        .kit_marks
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner());
    if plan.remembered {
        crate::sync::join_kit::mark_written(inner)?;
    }
    let rewriting = Cell::new(false);
    let recovery_kit = match adopt(
        inner,
        session,
        expected_epoch,
        (*key, synced.payload),
        secrets,
        &plan,
        &rewriting,
    ) {
        Ok(kit) => kit,
        Err(failure) => {
            let untouched =
                !rewriting.get() || matches!(vault_opens_with_kit(session, &plan.text), Ok(false));
            if untouched {
                let _ = crate::sync::join_kit::forget(&inner.dir);
            }
            return Err(failure);
        }
    };
    if !plan.remembered {
        let _ = crate::sync::join_kit::forget(&inner.dir);
    }
    #[cfg(test)]
    join_hook("vault adopted");
    pending.activated_epoch = journal.epoch_after;
    pending.pending_join = None;
    pending.pending_confirmation = None;
    save_state(inner, &pending)?;
    #[cfg(test)]
    join_hook("join finished");
    let _ = files::remove_journal(&inner.dir);
    Ok(SyncJoinStatus {
        entry_count,
        revision,
        recovery_kit,
    })
}

pub(crate) fn join_with_code(
    inner: &Inner,
    session: &VaultSession,
    code: &str,
    device_name: &str,
    master_password: &[u8],
    kept_kit: Option<&[u8]>,
) -> Result<SyncJoinStatus, SyncFailure> {
    if code.trim().is_empty() || code.len() > 256 {
        return Err(SyncFailure::InvalidInput);
    }
    let label = validate_device_name(device_name)?;
    let existing = read_join_state(inner)?;
    if existing.is_none() && files::state_path(&inner.dir).exists() {
        return Err(SyncFailure::IdentityLost);
    }
    if existing
        .as_ref()
        .is_some_and(|state| state.pending_join.is_none())
    {
        return Err(SyncFailure::InvalidInput);
    }
    verify_password(session, master_password)?;
    let kept_kit = kept_kit.map(kept_kit_text).transpose()?;
    if let Some(kit) = kept_kit.as_deref() {
        verify_kept_kit(session, kit)?;
    }
    let secrets = JoinSecrets {
        master_password,
        kept_kit: kept_kit.as_deref().map(String::as_str),
    };
    let phone_key = crate::sync::sealing::session_key(session)?;
    let found = load_identity(&inner.dir, &inner.protector, &phone_key)?;
    let client = connect(inner)?;
    check_available(&client)?;
    let identity = match found {
        Some(identity) => identity,
        None if existing.is_some() => return Err(SyncFailure::IdentityLost),
        None => {
            require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
            let identity = DeviceIdentity::generate().map_err(|_| SyncFailure::Internal)?;
            let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
            identity
                .save_sealed(&files::identity_path(&inner.dir), &adapter, &phone_key)
                .map_err(|_| SyncFailure::StorageFailed)?;
            identity
        }
    };
    if let Some(pending) = existing {
        if pending.device_id != identity.device_id {
            return Err(SyncFailure::IdentityLost);
        }
        if let Some(journal) = join_journal(inner, &phone_key, &pending)? {
            return resume_join(
                inner, session, &client, &identity, pending, journal, secrets,
            );
        }
        let package = wait_for_package(inner, session, &client, &identity, &pending)?;
        return complete_join(
            inner, session, &client, &identity, pending, package, secrets,
        );
    }
    let signing_key = URL_SAFE_NO_PAD.encode(identity.signing_public_key());
    let package_key = URL_SAFE_NO_PAD.encode(identity.package_public_key());
    let advertisement = NewDeviceIdentity {
        device_id: identity.device_id.clone(),
        signing_key,
        package_key: package_key_commitment(&package_key),
        label: label.clone(),
    }
    .encode()
    .ok_or(SyncFailure::InvalidInput)?;
    let offer = Offer::begin(code, &advertisement).map_err(|_| SyncFailure::InvalidInput)?;
    let outcome = (|| -> Result<SyncJoinStatus, SyncFailure> {
        begin_pairing(inner, &client, &identity, &offer)?;
        let answer = poll_answer(inner, &client)?;
        let completed = offer
            .finish(&answer)
            .map_err(|_| SyncFailure::ServerRefused)?;
        let approver =
            ApproverIdentity::decode(&completed.approver_ad).ok_or(SyncFailure::ServerRefused)?;
        let mut pending = new_join_state(&identity, &approver, &completed.confirmation);
        save_state(inner, &pending)?;
        let package = wait_for_package(inner, session, &client, &identity, &pending)?;
        let entries = {
            let raw = client
                .get(
                    &format!("{PATH_DEVICE_LIST}?after=0"),
                    MAX_RESPONSE_BYTES as i64,
                )
                .map_err(|problem| failure(inner, problem))?;
            let view: sesame_sync::wire::Entries = parse(&raw)?;
            view.entries
        };
        apply_join_package(&mut pending, &identity, &entries, &package)
            .map_err(|_| SyncFailure::Fork)?;
        save_state(inner, &pending)?;
        complete_join(
            inner, session, &client, &identity, pending, package, secrets,
        )
    })();
    if outcome.is_err() && read_join_state(inner)?.is_none() {
        let _ = client.signed(
            &identity,
            "DELETE",
            &pairing_cancel_path(&identity.device_id),
            None,
            MAX_RESPONSE_BYTES as i64,
        );
        if files::remove_state(&inner.dir).is_ok() {
            let _ = files::remove_identity(&inner.dir);
        }
    }
    outcome
}
