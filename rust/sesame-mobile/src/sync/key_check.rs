use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sesame_core::crypto::bytes_match;
use sesame_core::{atomic_replace, UnlockedVault};
use zeroize::Zeroizing;

use crate::sync::protector::{protection_failure, require_key, KeyUse};
use crate::sync::{Inner, SyncFailure};

const FILE_NAME: &str = "sync-key-check.bin";
const LABEL: &[u8] = b"sesame-android-sync-key-check-v1";
const MAX_FILE_BYTES: u64 = 4 * 1024;

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub(crate) struct KeyCheck {
    vault_id: String,
    epoch: u64,
    check: String,
}

pub(crate) fn key_check_path(dir: &Path) -> PathBuf {
    dir.join(FILE_NAME)
}

fn digest(vault_id: &str, epoch: u64, key: &[u8; 32]) -> String {
    let mut input = Zeroizing::new(Vec::with_capacity(LABEL.len() + vault_id.len() + 48));
    input.extend_from_slice(LABEL);
    input.extend_from_slice(&(vault_id.len() as u64).to_be_bytes());
    input.extend_from_slice(vault_id.as_bytes());
    input.extend_from_slice(&epoch.to_be_bytes());
    input.extend_from_slice(key);
    sesame_sync::state::payload_digest(&input)
}

impl KeyCheck {
    pub(crate) fn of(vault_id: &str, epoch: u64, key: &[u8; 32]) -> Self {
        Self {
            vault_id: vault_id.to_string(),
            epoch,
            check: digest(vault_id, epoch, key),
        }
    }

    pub(crate) fn describes(&self, vault_id: &str, epoch: u64, key: &[u8; 32]) -> bool {
        self.vault_id == vault_id
            && self.epoch == epoch
            && bytes_match(
                self.check.as_bytes(),
                digest(vault_id, epoch, key).as_bytes(),
            )
    }

    pub(crate) fn describes_vault(
        &self,
        vault_id: &str,
        epoch: u64,
        vault: &UnlockedVault,
    ) -> bool {
        vault
            .expose_vault_key(|key| Ok(self.describes(vault_id, epoch, key)))
            .unwrap_or(false)
    }
}

pub(crate) fn record(
    inner: &Inner,
    vault_id: &str,
    epoch: u64,
    key: &[u8; 32],
) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let body = serde_json::to_vec(&KeyCheck::of(vault_id, epoch, key))
        .map_err(|_| SyncFailure::Internal)?;
    let protected = inner.protector.protect(body).map_err(protection_failure)?;
    atomic_replace(&key_check_path(&inner.dir), &protected).map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn load(inner: &Inner) -> Option<KeyCheck> {
    let path = key_check_path(&inner.dir);
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_FILE_BYTES {
        return None;
    }
    let protected = std::fs::read(&path).ok()?;
    let body = inner.protector.unprotect(protected).ok()?;
    serde_json::from_slice(&body).ok()
}

pub(crate) fn forget(dir: &Path) -> Result<(), SyncFailure> {
    match std::fs::remove_file(key_check_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}

#[cfg(test)]
mod tests {
    use super::KeyCheck;

    const KEY: [u8; 32] = [7u8; 32];

    #[test]
    fn a_check_describes_only_its_own_vault_epoch_and_key() {
        let check = KeyCheck::of("vaultFictional01", 3, &KEY);

        assert!(check.describes("vaultFictional01", 3, &KEY));
        assert!(!check.describes("vaultFictional01", 2, &KEY));
        assert!(!check.describes("vaultFictional02", 3, &KEY));
        assert!(!check.describes("vaultFictional01", 3, &[8u8; 32]));
    }

    #[test]
    fn a_check_is_a_digest_and_not_the_key() {
        let check = KeyCheck::of("vaultFictional01", 3, &KEY);
        let body = serde_json::to_vec(&check).expect("body");

        assert!(!body.windows(KEY.len()).any(|window| window == KEY));
        assert_ne!(check, KeyCheck::of("vaultFictional01", 4, &KEY));
    }
}
