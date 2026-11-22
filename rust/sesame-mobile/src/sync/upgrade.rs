use std::path::{Path, PathBuf};
use std::sync::Arc;

use sesame_core::api::OpenedVault;
use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::VaultFile;
use sesame_core::{UnlockedVault, UpgradeDigests};
use sesame_sync::state::{digest_describes, SyncState};

use crate::sync::protector::ProtectionAdapter;
use crate::sync::transfer::{save_state, JoinedVault, RunError, VaultFit};
use crate::sync::Inner;

pub(crate) fn upgrade_path(dir: &Path) -> PathBuf {
    sesame_sync::state::upgrade_path(dir)
}

pub(crate) fn forget(dir: &Path) -> Result<(), String> {
    sesame_sync::state::forget_protected(&upgrade_path(dir))
}

fn load(inner: &Inner) -> Option<UpgradeDigests> {
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    sesame_sync::state::read_upgrade_with(&upgrade_path(&inner.dir), &adapter)
}

fn save(inner: &Inner, upgrade: &UpgradeDigests) -> Result<(), String> {
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    sesame_sync::state::write_upgrade_with(&upgrade_path(&inner.dir), upgrade, &adapter)
}

fn state_files_exist(inner: &Inner) -> bool {
    sesame_sync::state::tagged_files_exist(&crate::sync::files::state_path(&inner.dir))
}

pub(crate) fn remember(vault: &mut UnlockedVault, file: &VaultFile, opened: &OpenedVault) {
    if !opened.migrated {
        return;
    }
    let Ok(original) = VaultLoader::authenticate(file, Credential::VaultKey(&opened.key)) else {
        return;
    };
    if let Ok(digests) = sesame_sync::state::upgrade_digests(original.payload(), &opened.payload) {
        vault.remember_upgrade_digests(digests);
    }
}

pub(crate) fn record(inner: &Inner, vault: &mut UnlockedVault) {
    match vault.upgrade_digests() {
        Some(upgrade) => {
            if state_files_exist(inner) {
                let _ = save(inner, upgrade);
            }
        }
        None => recall(inner, vault),
    }
}

pub(crate) fn recall(inner: &Inner, vault: &mut UnlockedVault) {
    if vault.upgrade_digests().is_some() {
        return;
    }
    if let Some(upgrade) = load(inner) {
        vault.remember_upgrade_digests(upgrade);
    }
}

pub(crate) fn digest_to_adopt(
    state: &SyncState,
    vault: &UnlockedVault,
) -> Result<Option<String>, String> {
    if let Some(digest) = vault
        .upgrade_digests()
        .and_then(|upgrade| state.digest_after_upgrade(upgrade))
    {
        return Ok(Some(digest));
    }
    let payload = vault.open_payload()?;
    state.upgraded_digest(&payload)
}

pub(crate) fn vault_has_local_changes(
    state: &SyncState,
    vault: &UnlockedVault,
) -> Result<bool, String> {
    let payload = vault.open_payload()?;
    match digest_to_adopt(state, vault)? {
        Some(digest) => Ok(!digest_describes(&digest, &payload)?),
        None => state.has_local_changes(&payload),
    }
}

pub(crate) fn settle(
    inner: &Inner,
    state: &SyncState,
    joined: &JoinedVault,
    vault: &mut UnlockedVault,
) -> Result<Option<SyncState>, RunError> {
    if vault.format_upgrade_pending() {
        return Ok(None);
    }
    let fit = crate::sync::transfer::is_joined_vault(joined, vault)
        .map_err(|_| RunError::Storage("Sesame could not read the vault for Sync.".to_string()))?;
    if fit != VaultFit::Joined {
        return Ok(None);
    }
    let adopted = match digest_to_adopt(state, vault)
        .map_err(|_| RunError::Storage("Sesame could not read the vault for Sync.".to_string()))?
    {
        Some(digest) => {
            let mut next = state.clone();
            next.payload_digest = digest;
            save_state(inner, &next)?;
            Some(next)
        }
        None => None,
    };
    vault.forget_upgrade_digests();
    let _ = forget(&inner.dir);
    Ok(adopted)
}

pub(crate) fn settle_after_unlock(inner: &Inner, vault: &mut UnlockedVault) {
    if !state_files_exist(inner) {
        return;
    }
    let Some(_run) = inner.coordinator.begin_manual() else {
        return;
    };
    let Ok(Some(state)) = crate::sync::transfer::load_state(inner) else {
        return;
    };
    if state.pending_join.is_some() {
        return;
    }
    let joined = JoinedVault::load(inner, &state);
    let _ = settle(inner, &state, &joined, vault);
}
