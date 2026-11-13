use std::sync::Arc;

use sesame_core::VaultResult;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::DeviceProtector;

use crate::sync::files::identity_path;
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

pub(crate) fn load_identity(
    dir: &std::path::Path,
    protector: &Arc<dyn SyncDeviceProtector>,
) -> Result<Option<DeviceIdentity>, SyncFailure> {
    let path = identity_path(dir);
    match std::fs::symlink_metadata(&path) {
        Ok(metadata) if metadata.is_file() => {}
        Ok(_) => return Err(SyncFailure::IdentityLost),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(_) => return Err(SyncFailure::StorageFailed),
    }
    protector.ensure_available().map_err(|error| match error {
        SyncProtectionError::KeyInvalidated => SyncFailure::IdentityLost,
        _ => SyncFailure::StorageFailed,
    })?;
    let adapter = ProtectionAdapter::new(Arc::clone(protector));
    match DeviceIdentity::load_with(&path, &adapter) {
        Ok(identity) => Ok(Some(identity)),
        Err(error) if error == KEY_INVALIDATED_MESSAGE => Err(SyncFailure::IdentityLost),
        Err(_) => Err(SyncFailure::IdentityLost),
    }
}

pub(crate) fn ensure_protection(
    protector: &Arc<dyn SyncDeviceProtector>,
) -> Result<(), SyncFailure> {
    protector.ensure_available().map_err(|error| match error {
        SyncProtectionError::KeyInvalidated => SyncFailure::IdentityLost,
        _ => SyncFailure::StorageFailed,
    })
}
