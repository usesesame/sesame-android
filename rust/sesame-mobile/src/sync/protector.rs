use std::path::Path;
use std::sync::Arc;

use sesame_core::VaultResult;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::DeviceProtector;

use crate::sync::files::{connection_path, identity_path, journal_path, state_path};
use crate::sync::upgrade::upgrade_path;
use crate::sync::{SyncDeviceProtector, SyncFailure, SyncProtectionError, KEY_INVALIDATED_MESSAGE};

pub(crate) struct ProtectionAdapter {
    inner: Arc<dyn SyncDeviceProtector>,
}

impl ProtectionAdapter {
    pub(crate) fn new(inner: Arc<dyn SyncDeviceProtector>) -> Self {
        Self { inner }
    }
}

fn protector_message(error: SyncProtectionError) -> String {
    match error {
        SyncProtectionError::KeyInvalidated => KEY_INVALIDATED_MESSAGE.to_string(),
        SyncProtectionError::Unavailable => {
            "Sesame Sync device protection is unavailable.".to_string()
        }
        SyncProtectionError::Malformed => "Sesame Sync protected data is malformed.".to_string(),
        SyncProtectionError::UnsupportedVersion => {
            "Sesame Sync protected data needs a newer Sesame.".to_string()
        }
        SyncProtectionError::Tampered => {
            "Sesame Sync protected data failed authentication.".to_string()
        }
    }
}

impl DeviceProtector for ProtectionAdapter {
    fn ensure_available(&self) -> VaultResult<()> {
        self.inner.ensure_available().map_err(protector_message)
    }

    fn protect(&self, plaintext: &[u8]) -> VaultResult<Vec<u8>> {
        self.inner
            .protect(plaintext.to_vec())
            .map_err(protector_message)
    }

    fn unprotect(&self, protected: &[u8]) -> VaultResult<Vec<u8>> {
        self.inner
            .unprotect(protected.to_vec())
            .map_err(protector_message)
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum KeyUse {
    Read,
    Write,
}

pub(crate) fn protection_failure(error: SyncProtectionError) -> SyncFailure {
    match error {
        SyncProtectionError::KeyInvalidated => SyncFailure::IdentityLost,
        _ => SyncFailure::StorageFailed,
    }
}

fn present(path: &Path) -> bool {
    std::fs::symlink_metadata(path).is_ok()
}

fn tagged_present(path: &Path) -> bool {
    present(path) || sesame_sync::state::tagged_files_exist(path)
}

pub(crate) fn protected_files_exist(dir: &Path) -> bool {
    present(&connection_path(dir))
        || present(&identity_path(dir))
        || present(&journal_path(dir))
        || tagged_present(&state_path(dir))
        || tagged_present(&upgrade_path(dir))
        || present(&crate::sync::key_check::key_check_path(dir))
        || present(&crate::sync::reseal::reseal_path(dir))
        || present(&crate::sync::join_kit::join_kit_path(dir))
}

pub(crate) fn require_key(
    dir: &Path,
    protector: &Arc<dyn SyncDeviceProtector>,
    purpose: KeyUse,
) -> Result<(), SyncFailure> {
    match protector.ensure_available() {
        Ok(()) => Ok(()),
        Err(SyncProtectionError::KeyInvalidated) if !protected_files_exist(dir) => match purpose {
            KeyUse::Read => Ok(()),
            KeyUse::Write => {
                protector.create_key().map_err(protection_failure)?;
                protector.ensure_available().map_err(protection_failure)
            }
        },
        Err(error) => Err(protection_failure(error)),
    }
}

pub(crate) fn load_identity(
    dir: &Path,
    protector: &Arc<dyn SyncDeviceProtector>,
    vault_key: &[u8; 32],
) -> Result<Option<DeviceIdentity>, SyncFailure> {
    let path = identity_path(dir);
    match std::fs::symlink_metadata(&path) {
        Ok(metadata) if metadata.is_file() => {}
        Ok(_) => return Err(SyncFailure::IdentityLost),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(_) => return Err(SyncFailure::StorageFailed),
    }
    require_key(dir, protector, KeyUse::Read)?;
    let adapter = ProtectionAdapter::new(Arc::clone(protector));
    DeviceIdentity::load_sealed(&path, &adapter, vault_key)
        .map(Some)
        .map_err(|message| keys_failure(&message))
}

pub(crate) fn keys_failure(message: &str) -> SyncFailure {
    match message {
        sesame_sync::identity::OLDER_KEYS
        | sesame_sync::identity::LIST_NOT_PINNED
        | sesame_sync::seal::SEALED_FOR_ANOTHER_KEY
        | sesame_sync::seal::SEAL_DAMAGED => SyncFailure::KeysUnusable,
        _ => SyncFailure::IdentityLost,
    }
}
