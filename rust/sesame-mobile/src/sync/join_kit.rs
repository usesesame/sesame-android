use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};
use sesame_core::atomic_replace;
use zeroize::Zeroizing;

use crate::sync::protector::{protection_failure, require_key, KeyUse};
use crate::sync::{Inner, SyncFailure};

const FILE_NAME: &str = "sync-join-kit.bin";
const MAX_FILE_BYTES: u64 = 4 * 1024;

#[derive(Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
struct Stored {
    kit: String,
    epoch: u64,
}

pub(crate) fn join_kit_path(dir: &Path) -> PathBuf {
    dir.join(FILE_NAME)
}

pub(crate) fn remember(inner: &Inner, kit: &str, epoch: u64) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let body = Zeroizing::new(
        serde_json::to_vec(&Stored {
            kit: kit.to_string(),
            epoch,
        })
        .map_err(|_| SyncFailure::Internal)?,
    );
    let protected = inner
        .protector
        .protect(body.to_vec())
        .map_err(protection_failure)?;
    atomic_replace(&join_kit_path(&inner.dir), &protected).map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn load(inner: &Inner) -> Option<(Zeroizing<String>, u64)> {
    let path = join_kit_path(&inner.dir);
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_FILE_BYTES {
        return None;
    }
    let protected = std::fs::read(&path).ok()?;
    let body = Zeroizing::new(inner.protector.unprotect(protected).ok()?);
    let stored: Stored = serde_json::from_slice(&body).ok()?;
    Some((Zeroizing::new(stored.kit), stored.epoch))
}

pub(crate) fn forget(dir: &Path) -> Result<(), SyncFailure> {
    match std::fs::remove_file(join_kit_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}
