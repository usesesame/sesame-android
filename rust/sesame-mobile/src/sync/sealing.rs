use std::sync::Arc;

use sesame_core::UnlockedVault;
use sesame_sync::devicelist::DeviceList;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::rekey_journal::{Journal, Purpose};
use sesame_sync::seal::Sealed;
use sesame_sync::state::SyncState;
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::session::VaultSession;
use crate::sync::files::identity_path;
use crate::sync::protector::{
    load_identity, protection_failure, require_key, KeyUse, ProtectionAdapter,
};
use crate::sync::{Inner, SyncFailure};

const FILE_AAD_LABEL: &str = "sesame-android-sync-file";

pub(crate) fn key_of(vault: &UnlockedVault) -> Result<Zeroizing<[u8; 32]>, MobileError> {
    vault
        .expose_vault_key(|key| Ok(Zeroizing::new(*key)))
        .map_err(|_| MobileError::Internal)
}

pub(crate) fn session_key(session: &VaultSession) -> Result<Zeroizing<[u8; 32]>, SyncFailure> {
    session
        .with_core(|core| key_of(core.vault_ref()?))
        .map_err(|error| match error {
            MobileError::Locked => SyncFailure::Locked,
            _ => SyncFailure::Internal,
        })
}

fn aad(purpose: &str) -> Vec<u8> {
    let mut aad = sesame_sync::canonical::Canonical::new(FILE_AAD_LABEL);
    aad.text(purpose);
    aad.bytes()
}

pub(crate) fn seal_for(
    keys: &[&[u8; 32]],
    purpose: &str,
    plaintext: &[u8],
) -> Result<Vec<Sealed>, SyncFailure> {
    let aad = aad(purpose);
    let mut seals: Vec<Sealed> = Vec::with_capacity(keys.len());
    for key in keys {
        let id = sesame_sync::seal::seal_id(key);
        if seals.iter().any(|sealed| sealed.seal_id == id) {
            continue;
        }
        seals.push(
            sesame_sync::seal::seal(key, purpose, &aad, plaintext)
                .map_err(|_| SyncFailure::Internal)?,
        );
    }
    Ok(seals)
}

pub(crate) fn open_with(
    seals: &[Sealed],
    key: &[u8; 32],
    purpose: &str,
) -> Option<Zeroizing<Vec<u8>>> {
    sesame_sync::seal::open(seals, key, purpose, &aad(purpose)).ok()
}

pub(crate) fn protect_seals(inner: &Inner, seals: &[Sealed]) -> Result<Vec<u8>, SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let listed = Zeroizing::new(serde_json::to_vec(seals).map_err(|_| SyncFailure::Internal)?);
    inner
        .protector
        .protect(listed.to_vec())
        .map_err(protection_failure)
}

pub(crate) fn unprotect_seals(inner: &Inner, protected: &[u8]) -> Option<Vec<Sealed>> {
    let opened = Zeroizing::new(inner.protector.unprotect(protected.to_vec()).ok()?);
    serde_json::from_slice(&opened).ok()
}

pub(crate) fn adapter(inner: &Inner) -> ProtectionAdapter {
    ProtectionAdapter::new(Arc::clone(&inner.protector))
}

pub(crate) fn add_identity_seal(
    inner: &Inner,
    current: &[u8; 32],
    next: &[u8; 32],
) -> Result<(), SyncFailure> {
    let path = identity_path(&inner.dir);
    if !path.exists() {
        return Ok(());
    }
    sesame_sync::identity::add_seal(&path, &adapter(inner), current, next)
        .map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn keep_identity_seal(inner: &Inner, key: &[u8; 32]) {
    let _ = sesame_sync::identity::keep_seal_for(&identity_path(&inner.dir), &adapter(inner), key);
}

pub(crate) fn after_unlock(inner: &Inner, vault: &UnlockedVault) {
    let Ok(key) = key_of(vault) else {
        return;
    };
    keep_identity_seal(inner, &key);
    crate::sync::join_kit::keep_seal_for(inner, &key);
    forget_finished_join_journal(inner, &key);
}

pub(crate) fn checked_identity(
    inner: &Inner,
    vault_key: &[u8; 32],
    state: &SyncState,
) -> Result<Option<DeviceIdentity>, SyncFailure> {
    let Some(identity) = load_identity(&inner.dir, &inner.protector, vault_key)? else {
        return Ok(None);
    };
    require_pinned_list(inner, vault_key, &identity, state)?;
    Ok(Some(identity))
}

fn require_pinned_list(
    inner: &Inner,
    vault_key: &[u8; 32],
    identity: &DeviceIdentity,
    state: &SyncState,
) -> Result<(), SyncFailure> {
    if state.pending_join.is_some() {
        return Ok(());
    }
    let list = state.list().map_err(|_| SyncFailure::IdentityLost)?;
    identity
        .require_pinned(&list)
        .map_err(|_| SyncFailure::IdentityLost)?;
    if identity
        .pinned_list()
        .is_some_and(|pinned| pinned.index < list.head())
    {
        let _ = pin_list(inner, vault_key, &list);
    }
    Ok(())
}

pub(crate) fn pin_list(
    inner: &Inner,
    vault_key: &[u8; 32],
    list: &DeviceList,
) -> Result<(), SyncFailure> {
    sesame_sync::identity::pin_list(&identity_path(&inner.dir), &adapter(inner), vault_key, list)
        .map(|_| ())
        .map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn forget_finished_join_journal(inner: &Inner, vault_key: &[u8; 32]) {
    let path = crate::sync::files::journal_path(&inner.dir);
    if !sesame_sync::rekey_journal::is_pending(&path) {
        return;
    }
    let Ok(journal) = Journal::load_sealed_with(&path, &adapter(inner), vault_key) else {
        return;
    };
    if journal.purpose != Purpose::Join {
        return;
    }
    let Some(state) = sesame_sync::state::read_protected_with(
        &crate::sync::files::state_path(&inner.dir),
        &adapter(inner),
    ) else {
        return;
    };
    if state.pending_join.is_none()
        && state.vault_id == journal.vault_id
        && state.activated_epoch >= journal.epoch_after
    {
        let _ = crate::sync::files::remove_journal(&inner.dir);
    }
}
