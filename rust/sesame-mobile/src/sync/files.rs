use std::path::{Path, PathBuf};
use std::sync::Arc;

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::types::{CustomServerPin, ServiceConnectionFile};
use sesame_core::{atomic_replace, SERVICE_CONNECTION_FORMAT_VERSION};
use sesame_sync::server_address::ServerAddress;
use sesame_sync::server_trust::pin_key;
use zeroize::Zeroize;

use crate::sync::protector::{protection_failure, require_key, KeyUse, ProtectionAdapter};
use crate::sync::{Inner, SyncDeviceProtector, SyncFailure, SyncLocalStatus};

const CONNECTION_FILE_NAME: &str = "service-connection.json";
const META_FILE_NAME: &str = "sync-meta.txt";
const KIT_WRITTEN_FILE_NAME: &str = "sync-kit-written.txt";
const KEY_LEFT_FILE_NAME: &str = "sync-key-left.txt";
const BOUND_TOKEN_PREFIX: &str = "sesame-server-token-v1\n";
const MAX_CONNECTION_BYTES: u64 = 64 * 1024;

pub(crate) fn connection_path(dir: &Path) -> PathBuf {
    dir.join(CONNECTION_FILE_NAME)
}

pub(crate) fn state_path(dir: &Path) -> PathBuf {
    sesame_sync::state::state_path(dir)
}

pub(crate) fn identity_path(dir: &Path) -> PathBuf {
    sesame_sync::identity::identity_path(dir)
}

pub(crate) fn meta_path(dir: &Path) -> PathBuf {
    dir.join(META_FILE_NAME)
}

pub(crate) fn journal_path(dir: &Path) -> PathBuf {
    sesame_sync::rekey_journal::journal_path(dir)
}

fn kit_written_path(dir: &Path) -> PathBuf {
    dir.join(KIT_WRITTEN_FILE_NAME)
}

pub(crate) fn mark_kit_written(inner: &Inner, package_digest: &str) -> Result<(), SyncFailure> {
    require_writable(inner)?;
    atomic_replace(&kit_written_path(&inner.dir), package_digest.as_bytes())
        .map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn kit_written(dir: &Path, package_digest: &str) -> bool {
    std::fs::read(kit_written_path(dir)).is_ok_and(|stored| stored == package_digest.as_bytes())
}

pub(crate) fn clear_kit_written(dir: &Path) -> Result<(), SyncFailure> {
    match std::fs::remove_file(kit_written_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}

fn key_left_path(dir: &Path) -> PathBuf {
    dir.join(KEY_LEFT_FILE_NAME)
}

pub(crate) fn mark_key_left(dir: &Path) -> Result<(), SyncFailure> {
    std::fs::create_dir_all(dir).map_err(|_| SyncFailure::StorageFailed)?;
    atomic_replace(&key_left_path(dir), b"1").map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn key_left(dir: &Path) -> bool {
    key_left_path(dir).exists()
}

pub(crate) fn read_meta(dir: &Path) -> Option<u64> {
    let text = std::fs::read_to_string(meta_path(dir)).ok()?;
    text.trim().parse().ok()
}

pub(crate) fn holds_sync_files(dir: &Path) -> bool {
    [state_path(dir), identity_path(dir), journal_path(dir)]
        .iter()
        .any(|path| {
            !matches!(
                std::fs::symlink_metadata(path),
                Err(error) if error.kind() == std::io::ErrorKind::NotFound
            )
        })
}

pub(crate) fn require_writable(inner: &Inner) -> Result<(), SyncFailure> {
    if inner.retirement.is_retired() {
        return Err(SyncFailure::StorageFailed);
    }
    Ok(())
}

pub(crate) fn write_meta(inner: &Inner, at: u64) -> Result<(), SyncFailure> {
    require_writable(inner)?;
    atomic_replace(&meta_path(&inner.dir), format!("{at}\n").as_bytes())
        .map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn local_status(inner: &Inner) -> SyncLocalStatus {
    let enrolled = connection_path(&inner.dir).is_file();
    let joined = state_path(&inner.dir).is_file();
    let identity_present = identity_path(&inner.dir).is_file();
    SyncLocalStatus {
        enrolled,
        joined,
        identity_present,
    }
}

pub(crate) enum Target {
    Official {
        base_url: String,
    },
    Custom {
        address: ServerAddress,
        pin: CustomServerPin,
    },
}

impl Target {
    pub(crate) fn base_url(&self) -> &str {
        match self {
            Self::Official { base_url } => base_url,
            Self::Custom { address, .. } => address.as_str(),
        }
    }

    pub(crate) fn is_custom(&self) -> bool {
        matches!(self, Self::Custom { .. })
    }
}

pub(crate) struct StoredConnection {
    pub(crate) file: ServiceConnectionFile,
    pub(crate) target: Target,
    pub(crate) token: String,
}

impl Drop for StoredConnection {
    fn drop(&mut self) {
        self.token.zeroize();
    }
}

fn invalid() -> SyncFailure {
    SyncFailure::NotConfigured
}

pub(crate) fn read_connection(inner: &Inner) -> Result<Option<StoredConnection>, SyncFailure> {
    let path = connection_path(&inner.dir);
    let metadata = match std::fs::symlink_metadata(&path) {
        Ok(metadata) => metadata,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(_) => return Err(SyncFailure::StorageFailed),
    };
    if !metadata.is_file() || metadata.len() > MAX_CONNECTION_BYTES {
        return Err(invalid());
    }
    let bytes = std::fs::read(&path).map_err(|_| SyncFailure::StorageFailed)?;
    let file: ServiceConnectionFile = serde_json::from_slice(&bytes).map_err(|_| invalid())?;
    if file.format_version != SERVICE_CONNECTION_FORMAT_VERSION
        || file.protected_token.is_empty()
        || file.device_id.is_empty()
        || file.device_name.is_empty()
    {
        return Err(invalid());
    }
    let target = match &file.custom_server {
        None => {
            if file.api_base_url != inner.official_address.as_str() {
                return Err(invalid());
            }
            Target::Official {
                base_url: file.api_base_url.clone(),
            }
        }
        Some(pin) => {
            let address = ServerAddress::parse(&file.api_base_url).map_err(|_| invalid())?;
            if address.as_str() != file.api_base_url
                || address
                    .refuse_official_host(Some(inner.official_address.as_str()))
                    .is_err()
                || pin_key(pin).is_none()
            {
                return Err(invalid());
            }
            Target::Custom {
                address,
                pin: pin.clone(),
            }
        }
    };
    let protected = URL_SAFE_NO_PAD
        .decode(&file.protected_token)
        .map_err(|_| invalid())?;
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    let mut opened = sesame_sync::DeviceProtector::unprotect(&adapter, &protected)
        .map_err(SyncFailure::from_message)?;
    let text = std::str::from_utf8(&opened).map(str::to_owned);
    opened.zeroize();
    let text = text.map_err(|_| invalid())?;
    let token = unbound_token(&file.api_base_url, target.is_custom(), &text)?;
    Ok(Some(StoredConnection {
        file,
        target,
        token,
    }))
}

fn unbound_token(api_base_url: &str, custom: bool, stored: &str) -> Result<String, SyncFailure> {
    if !custom {
        return if stored.starts_with(BOUND_TOKEN_PREFIX) {
            Err(invalid())
        } else {
            Ok(stored.to_string())
        };
    }
    let rest = stored
        .strip_prefix(BOUND_TOKEN_PREFIX)
        .ok_or_else(invalid)?;
    let (origin, token) = rest.split_once('\n').ok_or_else(invalid)?;
    if origin != api_base_url || token.is_empty() {
        return Err(invalid());
    }
    Ok(token.to_string())
}

pub(crate) fn bind_token(address: &ServerAddress, token: &str) -> Vec<u8> {
    format!("{BOUND_TOKEN_PREFIX}{}\n{token}", address.as_str()).into_bytes()
}

pub(crate) fn write_connection(
    inner: &Inner,
    mut file: ServiceConnectionFile,
    token_bytes: Vec<u8>,
) -> Result<(), SyncFailure> {
    let protector: &Arc<dyn SyncDeviceProtector> = &inner.protector;
    require_key(&inner.dir, protector, KeyUse::Write)?;
    let protected = protector
        .protect(token_bytes.clone())
        .map_err(protection_failure)?;
    file.protected_token = URL_SAFE_NO_PAD.encode(protected);
    let bytes = serde_json::to_vec(&file).map_err(|_| SyncFailure::Internal)?;
    let path = connection_path(&inner.dir);
    atomic_replace(&path, &bytes).map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn remove_connection(inner: &Inner) -> Result<(), SyncFailure> {
    match std::fs::remove_file(connection_path(&inner.dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}

pub(crate) fn remove_identity(dir: &Path) -> Result<(), SyncFailure> {
    sesame_sync::identity::forget(&identity_path(dir)).map_err(|_| SyncFailure::StorageFailed)
}

pub(crate) fn remove_state(dir: &Path) -> Result<(), SyncFailure> {
    crate::sync::upgrade::forget(dir).map_err(|_| SyncFailure::StorageFailed)?;
    crate::sync::key_check::forget(dir)?;
    crate::sync::reseal::forget(dir)?;
    crate::sync::join_kit::forget(dir)?;
    sesame_sync::state::forget_protected(&state_path(dir))
        .map_err(|_| SyncFailure::StorageFailed)?;
    match std::fs::remove_file(meta_path(dir)) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(SyncFailure::StorageFailed),
    }
}

pub(crate) fn remove_everything(dir: &Path) -> Result<(), SyncFailure> {
    let entries = match std::fs::read_dir(dir) {
        Ok(entries) => entries,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(_) => return Err(SyncFailure::StorageFailed),
    };
    let mut removed = true;
    for entry in entries {
        let Ok(entry) = entry else {
            removed = false;
            continue;
        };
        let path = entry.path();
        let outcome = match std::fs::symlink_metadata(&path) {
            Ok(metadata) if metadata.is_dir() => std::fs::remove_dir_all(&path),
            Ok(_) => std::fs::remove_file(&path),
            Err(error) => Err(error),
        };
        removed &= outcome.is_ok();
    }
    if removed {
        Ok(())
    } else {
        Err(SyncFailure::StorageFailed)
    }
}

pub(crate) fn remove_journal(dir: &Path) -> Result<(), SyncFailure> {
    sesame_sync::rekey_journal::forget(&journal_path(dir))
        .map_err(|_| SyncFailure::StorageFailed)?;
    clear_kit_written(dir)
}
