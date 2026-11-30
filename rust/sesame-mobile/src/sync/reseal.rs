use std::path::{Path, PathBuf};

use sesame_core::crypto::bytes_match;
use sesame_core::{atomic_replace, UnlockedVault};
use sesame_sync::conflict_backup::backup_dir;
use zeroize::Zeroizing;

use crate::sync::conflict::reseal_backups;
use crate::sync::protector::{protection_failure, require_key, KeyUse};
use crate::sync::{Inner, SyncFailure};

const FILE_NAME: &str = "sync-reseal.bin";
const MAX_FILE_BYTES: u64 = 1024;

pub(crate) fn reseal_path(dir: &Path) -> PathBuf {
    dir.join(FILE_NAME)
}

pub(crate) fn remember(inner: &Inner, old_key: &[u8; 32]) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let protected = inner
        .protector
        .protect(old_key.to_vec())
        .map_err(protection_failure)?;
    atomic_replace(&reseal_path(&inner.dir), &protected).map_err(|_| SyncFailure::StorageFailed)
}

fn load(inner: &Inner) -> Option<Zeroizing<[u8; 32]>> {
    let path = reseal_path(&inner.dir);
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_FILE_BYTES {
        return None;
    }
    let protected = std::fs::read(&path).ok()?;
    let opened = Zeroizing::new(inner.protector.unprotect(protected).ok()?);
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
    let Some(old_key) = load(inner) else {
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
