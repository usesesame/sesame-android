use std::path::{Path, PathBuf};

use sesame_core::crypto::bytes_match;
use sesame_core::{atomic_replace, UnlockedVault};
use sesame_sync::conflict_backup::backup_dir;
use zeroize::Zeroizing;

use crate::sync::conflict::reseal_backups;
use crate::sync::sealing::{open_with, protect_seals, seal_for, unprotect_seals};
use crate::sync::{Inner, SyncFailure};

const FILE_NAME: &str = "sync-reseal.bin";
const MAX_FILE_BYTES: u64 = 4 * 1024;
const SEAL_PURPOSE: &str = "android-previous-key";

pub(crate) fn reseal_path(dir: &Path) -> PathBuf {
    dir.join(FILE_NAME)
}

pub(crate) fn remember(
    inner: &Inner,
    old_key: &[u8; 32],
    new_key: &[u8; 32],
) -> Result<(), SyncFailure> {
    let seals = seal_for(&[old_key, new_key], SEAL_PURPOSE, old_key)?;
    let protected = protect_seals(inner, &seals)?;
    atomic_replace(&reseal_path(&inner.dir), &protected).map_err(|_| SyncFailure::StorageFailed)
}

fn load(inner: &Inner, current_key: &[u8; 32]) -> Option<Zeroizing<[u8; 32]>> {
    let path = reseal_path(&inner.dir);
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_FILE_BYTES {
        return None;
    }
    let seals = unprotect_seals(inner, &std::fs::read(&path).ok()?)?;
    let opened = open_with(&seals, current_key, SEAL_PURPOSE)?;
    let key: [u8; 32] = opened.as_slice().try_into().ok()?;
    Some(Zeroizing::new(key))
}

pub(crate) fn forget(dir: &Path) -> Result<(), SyncFailure> {
    match std::fs::remove_file(reseal_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}

pub(crate) fn finish(inner: &Inner, vault: &UnlockedVault) {
    if !reseal_path(&inner.dir).exists() {
        return;
    }
    let Ok(current_key) = crate::sync::sealing::key_of(vault) else {
        return;
    };
    let Some(old_key) = load(inner, &current_key) else {
        return;
    };
    match vault.expose_vault_key(|current| Ok(bytes_match(current, &*old_key))) {
        Ok(true) => {
            let _ = forget(&inner.dir);
        }
        Ok(false) => {
            if reseal_backups(&backup_dir(&inner.dir), vault, &old_key) {
                let _ = forget(&inner.dir);
            }
        }
        Err(_) => {}
    }
}
