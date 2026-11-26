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
    #[serde(default)]
    written: bool,
}

pub(crate) fn join_kit_path(dir: &Path) -> PathBuf {
    dir.join(FILE_NAME)
}

pub(crate) fn remember(inner: &Inner, kit: &str, epoch: u64) -> Result<(), SyncFailure> {
    let written = read(inner).is_some_and(|stored| stored.written && stored.kit == kit);
    store(
        inner,
        &Stored {
            kit: kit.to_string(),
            epoch,
            written,
        },
    )
}

pub(crate) fn unmark_written(inner: &Inner) -> Result<(), SyncFailure> {
    match read(inner) {
        Some(mut stored) if stored.written => {
            stored.written = false;
            store(inner, &stored)
        }
        _ => Ok(()),
    }
}

pub(crate) fn mark_written(inner: &Inner) -> Result<(), SyncFailure> {
    let mut stored = read(inner).ok_or(SyncFailure::StorageFailed)?;
    stored.written = true;
    store(inner, &stored)
}

pub(crate) fn is_written(inner: &Inner) -> bool {
    read(inner).is_some_and(|stored| stored.written)
}

pub(crate) fn forget_unwritten(inner: &Inner) -> Result<(), SyncFailure> {
    match read(inner) {
        Some(stored) if !stored.written => forget(&inner.dir),
        _ => Ok(()),
    }
}

fn store(inner: &Inner, stored: &Stored) -> Result<(), SyncFailure> {
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let body = Zeroizing::new(serde_json::to_vec(stored).map_err(|_| SyncFailure::Internal)?);
    let protected = inner
        .protector
        .protect(body.to_vec())
        .map_err(protection_failure)?;
    atomic_replace(&join_kit_path(&inner.dir), &protected).map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn load(inner: &Inner) -> Option<(Zeroizing<String>, u64)> {
    read(inner).map(|stored| (Zeroizing::new(stored.kit), stored.epoch))
}

fn read(inner: &Inner) -> Option<Stored> {
    let path = join_kit_path(&inner.dir);
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_FILE_BYTES {
        return None;
    }
    let protected = std::fs::read(&path).ok()?;
    let body = Zeroizing::new(inner.protector.unprotect(protected).ok()?);
    serde_json::from_slice(&body).ok()
}

pub(crate) fn forget(dir: &Path) -> Result<(), SyncFailure> {
    match std::fs::remove_file(join_kit_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}
