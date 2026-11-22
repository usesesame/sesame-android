use std::path::{Path, PathBuf};
use std::sync::Arc;

use sesame_core::api::OpenedVault;
use sesame_core::backup::snapshot_vault_revision;
use sesame_core::crypto::{bytes_match, decrypt_bytes, encrypt_bytes};
use sesame_core::loader::{Credential, LoadFailure, VaultLoader};
use sesame_core::types::{CipherBlob, VaultPayload};
use sesame_core::{
    apply_restored_vault_file, atomic_replace, prepare_backup_for_restore, random_id,
    unix_timestamp, PreparedRestore, UnlockedVault, MAX_VAULT_FILE_BYTES,
};
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::password::password_text;
use crate::session::{SessionCore, VaultSession};

const BASELINE_FILE: &str = "vault.baseline";
const BACKUP_DIR: &str = "backups";
const STAGING_DIR: &str = "restore-staging";
const SAFETY_PREFIX: &str = "sesame-before-";
const SAFETY_SUFFIX: &str = ".sesame";
pub(crate) const JOIN_SAFETY_REASON: &str = "join";
const PREVIOUS_EXTENSION: &str = "sesame.prev";
const MAX_BASELINE_BYTES: u64 = 512;
const MAX_VAULT_ID_CHARACTERS: usize = 128;
const MAX_SAFETY_NAME_BYTES: usize = 128;
const MAX_SAFETY_COPIES_LISTED: usize = 200;
const MIGRATION_PREFIX: &str = "Sesame authenticated vault format";
const RESTORE_SAFETY_REASON: &str = "restore";
const RESEALED_RESTORE_AAD: &[u8] = b"sesame-android-restore-under-the-sync-key-v1";

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ReplaceCase {
    SameVault,
    SameVaultChangedOnPhone,
    DifferentVault,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct BackupStatus {
    pub vault_name: String,
    pub revision: u64,
    pub item_count: u32,
    pub changed_on_phone: bool,
    pub baseline_known: bool,
    pub baseline_set_at: Option<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct BackupInspection {
    pub token: String,
    pub vault_name: String,
    pub item_count: u32,
    pub login_count: u32,
    pub backup_revision: u64,
    pub phone_revision: u64,
    pub same_vault: bool,
    pub changed_on_phone: bool,
    pub backup_is_older: bool,
    pub setup_complete: bool,
    pub case: ReplaceCase,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReplaceOutcome {
    pub safety_copy: String,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SafetyCopy {
    pub name: String,
    pub reason: String,
    pub created_at: u64,
    pub size_bytes: u64,
}

pub(crate) struct PendingRestore {
    token: String,
    case: ReplaceCase,
    prepared: PreparedRestore,
    phone: PhoneStamp,
    resealed: Option<CipherBlob>,
}

#[derive(PartialEq, Eq)]
struct PhoneStamp {
    revision: u64,
    payload_nonce: String,
    key_wrap_nonce: String,
    recovery_wrap_nonce: Option<String>,
    pin_wrap_nonce: Option<String>,
    hello_ciphertext: Option<String>,
    setup_complete: bool,
}

struct Baseline {
    vault_id: String,
    revision: u64,
    set_at: u64,
}

pub(crate) fn valid_vault_id(id: &str) -> bool {
    let count = id.chars().count();
    count > 0 && count <= MAX_VAULT_ID_CHARACTERS && !id.chars().any(char::is_control)
}

fn vault_folder(vault: &Path) -> Result<&Path, MobileError> {
    vault.parent().ok_or(MobileError::Internal)
}

pub(crate) fn baseline_path(vault: &Path) -> Result<PathBuf, MobileError> {
    Ok(vault_folder(vault)?.join(BASELINE_FILE))
}

fn previous_path(vault: &Path) -> PathBuf {
    vault.with_extension(PREVIOUS_EXTENSION)
}

pub(crate) fn write_baseline(
    vault: &Path,
    vault_id: Option<&str>,
    revision: u64,
) -> Result<(), MobileError> {
    write_baseline_at(vault, vault_id, revision, unix_timestamp())
}

fn write_baseline_at(
    vault: &Path,
    vault_id: Option<&str>,
    revision: u64,
    set_at: u64,
) -> Result<(), MobileError> {
    let path = baseline_path(vault)?;
    let _ = std::fs::remove_file(&path);
    let id = vault_id
        .filter(|id| valid_vault_id(id))
        .ok_or(MobileError::Internal)?;
    let text = format!("{id}\n{revision}\n{set_at}\n");
    atomic_replace(&path, text.as_bytes()).map_err(|_| MobileError::StorageFailed)
}

pub(crate) fn carry_baseline(vault: &Path, vault_id: Option<&str>, before: u64, after: u64) {
    let Some(known) = read_baseline(vault) else {
        return;
    };
    if Some(known.vault_id.as_str()) != vault_id || known.revision != before {
        return;
    }
    let _ = write_baseline_at(vault, vault_id, after, known.set_at);
}

fn read_baseline(vault: &Path) -> Option<Baseline> {
    let path = baseline_path(vault).ok()?;
    let metadata = std::fs::symlink_metadata(&path).ok()?;
    if !metadata.is_file() || metadata.len() > MAX_BASELINE_BYTES {
        return None;
    }
    let text = std::fs::read_to_string(&path).ok()?;
    let mut lines = text.lines();
    let vault_id = lines.next()?.to_string();
    let revision = lines.next()?.parse().ok()?;
    let set_at = lines.next()?.parse().ok()?;
    if lines.next().is_some() || !valid_vault_id(&vault_id) {
        return None;
    }
    Some(Baseline {
        vault_id,
        revision,
        set_at,
    })
}

fn changed_since(baseline: Option<&Baseline>, vault_id: Option<&str>, revision: u64) -> bool {
    baseline
        .is_none_or(|known| Some(known.vault_id.as_str()) != vault_id || known.revision != revision)
}

fn count(value: usize) -> u32 {
    u32::try_from(value).unwrap_or(u32::MAX)
}

fn item_count(payload: &sesame_core::types::VaultPayload) -> usize {
    payload.entries.len()
        + payload.identities.len()
        + payload.secure_notes.len()
        + payload.cards.len()
        + payload.wifi_networks.len()
        + payload.ssh_keys.len()
        + payload.software_licenses.len()
        + payload.documents.len()
        + payload.custom_records.len()
}

fn load_error(failure: LoadFailure) -> MobileError {
    match failure {
        LoadFailure::WrongPassword | LoadFailure::WrongRecoveryKit | LoadFailure::WrongSecret => {
            MobileError::BackupWrongSecret
        }
        LoadFailure::NewerFormat { .. } => MobileError::BackupNewerFormat,
        LoadFailure::RecoveryRequired { .. } => MobileError::BackupNotUpgradable,
        LoadFailure::LocalIo => MobileError::StorageFailed,
        LoadFailure::Authentication
        | LoadFailure::UnsupportedFormat { .. }
        | LoadFailure::InvalidStructure
        | LoadFailure::UnsafeKdf
        | LoadFailure::SizeLimit => MobileError::BackupUnreadable,
    }
}

fn prepare_error(message: &str) -> MobileError {
    if message.starts_with(MIGRATION_PREFIX) {
        MobileError::BackupNotUpgradable
    } else {
        MobileError::StorageFailed
    }
}

struct AuthenticatedBackup {
    vault_name: String,
    item_count: usize,
    login_count: usize,
    setup_complete: bool,
    vault_id: Option<String>,
    opened: OpenedVault,
}

fn check_backup_size(content: &[u8]) -> Result<(), MobileError> {
    if content.is_empty() || content.len() as u64 > MAX_VAULT_FILE_BYTES {
        return Err(MobileError::BackupUnreadable);
    }
    Ok(())
}

fn authenticate_backup(content: &[u8], secret: &str) -> Result<AuthenticatedBackup, MobileError> {
    let opened = VaultLoader::load(content, Credential::PasswordOrRecoveryKit(secret))
        .map_err(load_error)?;
    Ok(AuthenticatedBackup {
        vault_name: opened.payload.vault_name.clone(),
        item_count: item_count(&opened.payload),
        login_count: opened.payload.entries.len(),
        setup_complete: opened.file.setup_complete,
        vault_id: opened.payload.vault_id.clone(),
        opened,
    })
}

fn reseal_under_phone_key(
    vault: &UnlockedVault,
    opened: &OpenedVault,
) -> Result<Option<CipherBlob>, MobileError> {
    let same_key = vault
        .expose_vault_key(|key| Ok(bytes_match(key, &*opened.key)))
        .map_err(|_| MobileError::Internal)?;
    if same_key {
        return Ok(None);
    }
    let bytes =
        Zeroizing::new(serde_json::to_vec(&opened.payload).map_err(|_| MobileError::Internal)?);
    vault
        .expose_vault_key(|key| encrypt_bytes(key, &bytes, RESEALED_RESTORE_AAD))
        .map(Some)
        .map_err(|_| MobileError::Internal)
}

fn phone_stamp(vault: &sesame_core::UnlockedVault) -> Result<PhoneStamp, MobileError> {
    let bytes = VaultLoader::read_bytes(&vault.path).map_err(|_| MobileError::BackupStale)?;
    let opened = vault
        .expose_vault_key(|key| {
            VaultLoader::load(&bytes, Credential::VaultKey(key))
                .map_err(|_| "The current vault could not be authenticated.".to_string())
        })
        .map_err(|_| MobileError::BackupStale)?;
    Ok(PhoneStamp {
        revision: opened.payload.revision,
        payload_nonce: opened.file.payload.nonce.clone(),
        key_wrap_nonce: opened.file.key_wrap.nonce.clone(),
        recovery_wrap_nonce: opened
            .file
            .recovery_wrap
            .as_ref()
            .map(|wrap| wrap.nonce.clone()),
        pin_wrap_nonce: opened
            .file
            .pin_wrap
            .as_ref()
            .map(|wrap| wrap.key_wrap.nonce.clone()),
        hello_ciphertext: opened
            .file
            .hello_wrap
            .as_ref()
            .map(|wrap| wrap.ciphertext.clone()),
        setup_complete: opened.file.setup_complete,
    })
}

struct StagedCandidate(PathBuf);

impl StagedCandidate {
    fn write(vault: &Path, content: &[u8]) -> Result<Self, MobileError> {
        let folder = vault_folder(vault)?.join(STAGING_DIR);
        std::fs::create_dir_all(&folder).map_err(|_| MobileError::StorageFailed)?;
        let path = folder.join(format!("candidate-{}.sesame", random_id()));
        let staged = Self(path);
        atomic_replace(&staged.0, content).map_err(|_| MobileError::StorageFailed)?;
        Ok(staged)
    }
}

impl Drop for StagedCandidate {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

struct SafetyName<'a> {
    reason: &'a str,
    created_at: u64,
}

fn parse_safety_name(name: &str) -> Option<SafetyName<'_>> {
    if name.len() > MAX_SAFETY_NAME_BYTES {
        return None;
    }
    let inner = name
        .strip_prefix(SAFETY_PREFIX)?
        .strip_suffix(SAFETY_SUFFIX)?;
    let (reason, rest) = inner.split_once('-')?;
    let (time, random) = rest.split_once('-')?;
    let reason_ok = !reason.is_empty() && reason.bytes().all(|byte| byte.is_ascii_lowercase());
    let time_ok = !time.is_empty() && time.bytes().all(|byte| byte.is_ascii_digit());
    let random_ok = !random.is_empty()
        && random
            .bytes()
            .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_');
    if !(reason_ok && time_ok && random_ok) {
        return None;
    }
    Some(SafetyName {
        reason,
        created_at: time.parse().ok()?,
    })
}

fn safety_path(vault: &Path, name: &str) -> Result<PathBuf, MobileError> {
    parse_safety_name(name).ok_or(MobileError::InvalidInput)?;
    let path = vault_folder(vault)?.join(BACKUP_DIR).join(name);
    let metadata = std::fs::symlink_metadata(&path).map_err(|_| MobileError::SafetyCopyNotFound)?;
    if !metadata.is_file() {
        return Err(MobileError::SafetyCopyNotFound);
    }
    Ok(path)
}

fn list_safety_copies(vault: &Path) -> Result<Vec<SafetyCopy>, MobileError> {
    let folder = vault_folder(vault)?.join(BACKUP_DIR);
    let entries = match std::fs::read_dir(&folder) {
        Ok(entries) => entries,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(_) => return Err(MobileError::StorageFailed),
    };
    let mut copies = Vec::new();
    for entry in entries.flatten() {
        let Ok(name) = entry.file_name().into_string() else {
            continue;
        };
        let Some(parsed) = parse_safety_name(&name) else {
            continue;
        };
        let Ok(metadata) = std::fs::symlink_metadata(entry.path()) else {
            continue;
        };
        if !metadata.is_file() {
            continue;
        }
        copies.push(SafetyCopy {
            reason: parsed.reason.to_string(),
            created_at: parsed.created_at,
            size_bytes: metadata.len(),
            name,
        });
    }
    copies.sort_by(|left, right| {
        right
            .created_at
            .cmp(&left.created_at)
            .then_with(|| left.name.cmp(&right.name))
    });
    copies.truncate(MAX_SAFETY_COPIES_LISTED);
    Ok(copies)
}

fn new_token() -> String {
    random_id()
}

fn same_json<T: serde::Serialize>(left: &T, right: &T) -> bool {
    match (serde_json::to_vec(left), serde_json::to_vec(right)) {
        (Ok(left), Ok(right)) => left == right,
        _ => false,
    }
}

fn copy_matches_vault(vault: &UnlockedVault, original: &[u8], copied: &[u8]) -> bool {
    if copied != original {
        return false;
    }
    let Ok(current) = vault.open_payload() else {
        return false;
    };
    vault
        .expose_vault_key(|key| {
            Ok(VaultLoader::load(copied, Credential::VaultKey(key))
                .map(|opened| {
                    same_json(&opened.file.kdf, &vault.kdf)
                        && same_json(&opened.file.key_wrap, &vault.key_wrap)
                        && same_json(&opened.payload, &*current)
                })
                .unwrap_or(false))
        })
        .unwrap_or(false)
}

pub(crate) fn keep_verified_safety_copy(
    vault: &UnlockedVault,
    reason: &str,
) -> Result<String, MobileError> {
    let original = VaultLoader::read_bytes(&vault.path).map_err(|_| MobileError::StorageFailed)?;
    let name = snapshot_vault_revision(&vault.path, reason)
        .map_err(|_| MobileError::StorageFailed)?
        .ok_or(MobileError::StorageFailed)?;
    let path = vault_folder(&vault.path)?.join(BACKUP_DIR).join(&name);
    let verified = VaultLoader::read_bytes(&path)
        .is_ok_and(|copied| copy_matches_vault(vault, &original, &copied));
    if !verified {
        let _ = std::fs::remove_file(&path);
        return Err(MobileError::StorageFailed);
    }
    Ok(name)
}

impl SessionCore {
    fn vault_path(&self) -> Result<PathBuf, MobileError> {
        Ok(self.vault_ref()?.path.clone())
    }

    pub(crate) fn backup_status(&self) -> Result<BackupStatus, MobileError> {
        let path = self.vault_path()?;
        let payload = self.open_payload()?;
        let baseline = read_baseline(&path);
        Ok(BackupStatus {
            vault_name: payload.vault_name.clone(),
            revision: payload.revision,
            item_count: count(item_count(&payload)),
            changed_on_phone: changed_since(
                baseline.as_ref(),
                payload.vault_id.as_deref(),
                payload.revision,
            ),
            baseline_known: baseline.is_some(),
            baseline_set_at: baseline.map(|known| known.set_at),
        })
    }

    pub(crate) fn export_backup(&self) -> Result<Vec<u8>, MobileError> {
        let path = self.vault_path()?;
        let mut bytes = VaultLoader::read_bytes(&path).map_err(|_| MobileError::StorageFailed)?;
        Ok(std::mem::take(&mut *bytes))
    }

    pub(crate) fn inspect_backup(
        &mut self,
        content: &[u8],
        master_password: &[u8],
    ) -> Result<BackupInspection, MobileError> {
        self.pending_restore = None;
        self.vault_path()?;
        check_backup_size(content)?;
        let secret = password_text(master_password)?;
        let authenticated = authenticate_backup(content, secret)?;
        self.finish_inspection(content, secret, authenticated)
    }

    pub(crate) fn inspect_pc_backup(
        &mut self,
        content: &[u8],
        master_password: &[u8],
        expected_vault_id: &str,
    ) -> Result<BackupInspection, MobileError> {
        if !valid_vault_id(expected_vault_id) {
            return Err(MobileError::InvalidInput);
        }
        self.vault_path()?;
        check_backup_size(content)?;
        let secret = password_text(master_password)?;
        let authenticated = authenticate_backup(content, secret)?;
        if authenticated.vault_id.as_deref() != Some(expected_vault_id) {
            return Err(MobileError::PcVaultMismatch);
        }
        self.pending_restore = None;
        self.finish_inspection(content, secret, authenticated)
    }

    fn finish_inspection(
        &mut self,
        content: &[u8],
        secret: &str,
        authenticated: AuthenticatedBackup,
    ) -> Result<BackupInspection, MobileError> {
        let path = self.vault_path()?;
        let staged = StagedCandidate::write(&path, content)?;
        let prepared = prepare_backup_for_restore(&staged.0, &path, secret)
            .map_err(|message| prepare_error(&message))?;
        drop(staged);
        let phone = phone_stamp(self.vault_ref()?)?;
        let payload = self.open_payload()?;
        let baseline = read_baseline(&path);
        let changed_on_phone = changed_since(
            baseline.as_ref(),
            payload.vault_id.as_deref(),
            phone.revision,
        );
        let same_vault =
            payload.vault_id.is_some() && prepared.vault_id() == payload.vault_id.as_deref();
        drop(payload);
        let resealed = if same_vault {
            reseal_under_phone_key(self.vault_ref()?, &authenticated.opened)?
        } else {
            None
        };
        drop(authenticated.opened);
        let case = match (same_vault, changed_on_phone) {
            (false, _) => ReplaceCase::DifferentVault,
            (true, true) => ReplaceCase::SameVaultChangedOnPhone,
            (true, false) => ReplaceCase::SameVault,
        };
        let token = new_token();
        let inspection = BackupInspection {
            token: token.clone(),
            vault_name: authenticated.vault_name,
            item_count: count(authenticated.item_count),
            login_count: count(authenticated.login_count),
            backup_revision: prepared.revision(),
            phone_revision: phone.revision,
            same_vault,
            changed_on_phone,
            backup_is_older: same_vault && prepared.revision() < phone.revision,
            setup_complete: authenticated.setup_complete,
            case,
        };
        self.pending_restore = Some(PendingRestore {
            token,
            case,
            prepared,
            phone,
            resealed,
        });
        Ok(inspection)
    }

    pub(crate) fn inspect_safety_copy(
        &mut self,
        name: &str,
        master_password: &[u8],
    ) -> Result<BackupInspection, MobileError> {
        self.pending_restore = None;
        let path = safety_path(&self.vault_path()?, name)?;
        let bytes = VaultLoader::read_bytes(&path).map_err(load_error)?;
        self.inspect_backup(&bytes, master_password)
    }

    pub(crate) fn replace_from_backup(
        &mut self,
        token: &str,
        confirmed: ReplaceCase,
    ) -> Result<ReplaceOutcome, MobileError> {
        let path = self.vault_path()?;
        let pending = self
            .pending_restore
            .take()
            .ok_or(MobileError::BackupStale)?;
        if pending.token != token {
            return Err(MobileError::BackupStale);
        }
        if pending.case != confirmed {
            return Err(MobileError::BackupCaseMismatch);
        }
        let current = phone_stamp(self.vault_ref()?)?;
        if current != pending.phone {
            return Err(MobileError::BackupStale);
        }
        let safety_copy = match self.payload_for_sync_key(&pending)? {
            Some(payload) => {
                let safety_copy =
                    keep_verified_safety_copy(self.vault_ref()?, RESTORE_SAFETY_REASON)?;
                self.commit(payload)?;
                let revision = self.open_payload()?.revision;
                let _ = std::fs::remove_file(previous_path(&path));
                let _ = write_baseline(&path, pending.prepared.vault_id(), revision);
                safety_copy
            }
            None => {
                let installed = apply_restored_vault_file(&path, &pending.prepared)
                    .map_err(|_| MobileError::StorageFailed)?;
                let _ = std::fs::remove_file(previous_path(&path));
                let _ = write_baseline(
                    &path,
                    pending.prepared.vault_id(),
                    pending.prepared.revision(),
                );
                installed.safety_backup_name.unwrap_or_default()
            }
        };
        self.lock();
        Ok(ReplaceOutcome { safety_copy })
    }

    fn payload_for_sync_key(
        &self,
        pending: &PendingRestore,
    ) -> Result<Option<VaultPayload>, MobileError> {
        let (Some(resealed), Some(sync)) = (pending.resealed.as_ref(), self.sync.as_ref()) else {
            return Ok(None);
        };
        let vault = self.vault_ref()?;
        if !crate::sync::transfer::seals_with_current_key(sync, vault) {
            return Ok(None);
        }
        let bytes = vault
            .expose_vault_key(|key| decrypt_bytes(key, resealed, RESEALED_RESTORE_AAD))
            .map_err(|_| MobileError::Internal)?;
        serde_json::from_slice(&bytes)
            .map(Some)
            .map_err(|_| MobileError::Internal)
    }

    pub(crate) fn cancel_replace(&mut self) {
        self.pending_restore = None;
    }

    pub(crate) fn safety_copies(&self) -> Result<Vec<SafetyCopy>, MobileError> {
        list_safety_copies(&self.vault_path()?)
    }

    pub(crate) fn delete_safety_copy(&mut self, name: &str) -> Result<(), MobileError> {
        let path = safety_path(&self.vault_path()?, name)?;
        std::fs::remove_file(path).map_err(|_| MobileError::StorageFailed)
    }

    pub(crate) fn vault_id(&self) -> Result<Option<String>, MobileError> {
        Ok(self.vault_ref()?.snapshot().vault_id.clone())
    }

    fn confirm_local_vault_removal(&self, master_password: &[u8]) -> Result<(), MobileError> {
        let path = self.vault_path()?;
        let secret = password_text(master_password)?;
        let bytes = VaultLoader::read_bytes(&path).map_err(|_| MobileError::StorageFailed)?;
        let opened = VaultLoader::load(&bytes, Credential::MasterPassword(secret))
            .map_err(|_| MobileError::PasswordIncorrect)?;
        drop(opened);
        Ok(())
    }

    pub(crate) fn delete_local_vault(&mut self, master_password: &[u8]) -> Result<(), MobileError> {
        self.confirm_local_vault_removal(master_password)?;
        let folder = self
            .vault_path()?
            .parent()
            .ok_or(MobileError::Internal)?
            .to_path_buf();
        self.lock();
        std::fs::remove_dir_all(folder).map_err(|_| MobileError::StorageFailed)
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn backup_status(&self) -> Result<BackupStatus, MobileError> {
        self.with_core(|core| core.backup_status())
    }

    pub fn export_backup(&self) -> Result<Vec<u8>, MobileError> {
        self.with_core(|core| core.export_backup())
    }

    pub fn inspect_backup(
        &self,
        content: Vec<u8>,
        master_password: Vec<u8>,
    ) -> Result<BackupInspection, MobileError> {
        let content = Zeroizing::new(content);
        let master_password = Zeroizing::new(master_password);
        self.with_core(|core| core.inspect_backup(&content, &master_password))
    }

    pub fn inspect_pc_backup(
        &self,
        content: Vec<u8>,
        master_password: Vec<u8>,
        expected_vault_id: String,
    ) -> Result<BackupInspection, MobileError> {
        let content = Zeroizing::new(content);
        let master_password = Zeroizing::new(master_password);
        self.with_core(|core| {
            core.inspect_pc_backup(&content, &master_password, &expected_vault_id)
        })
    }

    pub fn inspect_safety_copy(
        &self,
        name: String,
        master_password: Vec<u8>,
    ) -> Result<BackupInspection, MobileError> {
        let master_password = Zeroizing::new(master_password);
        self.with_core(|core| core.inspect_safety_copy(&name, &master_password))
    }

    pub fn replace_from_backup(
        &self,
        token: String,
        confirmed: ReplaceCase,
    ) -> Result<ReplaceOutcome, MobileError> {
        self.with_core(|core| core.replace_from_backup(&token, confirmed))
    }

    pub fn cancel_replace(&self) {
        let _ = self.with_core(|core| {
            core.cancel_replace();
            Ok(())
        });
    }

    pub fn safety_copies(&self) -> Result<Vec<SafetyCopy>, MobileError> {
        self.with_core(|core| core.safety_copies())
    }

    pub fn delete_safety_copy(&self, name: String) -> Result<(), MobileError> {
        self.with_core(|core| core.delete_safety_copy(&name))
    }

    pub fn vault_id(&self) -> Result<Option<String>, MobileError> {
        self.with_core(|core| core.vault_id())
    }

    pub fn delete_local_vault(
        &self,
        master_password: Vec<u8>,
        sync: Option<Arc<crate::sync::SyncService>>,
    ) -> Result<crate::sync::RemovalOutcome, MobileError> {
        let master_password = Zeroizing::new(master_password);
        let vault_file = self.with_core(|core| {
            core.confirm_local_vault_removal(&master_password)?;
            core.vault_path()
        })?;
        let Some(sync) = sync else {
            return Ok(self.remove_vault_last(
                &master_password,
                &vault_file,
                crate::sync::SyncLeaveResult::NotInSync,
            ));
        };
        let removal = crate::sync::removal::begin(sync.inner(), self, &master_password);
        if !removal.wipe() {
            return Ok(crate::sync::RemovalOutcome {
                sync: removal.leave(),
                vault: crate::sync::VaultRemoval::SyncNotWiped,
            });
        }
        Ok(self.remove_vault_last(&master_password, &vault_file, removal.leave()))
    }
}

impl VaultSession {
    fn remove_vault_last(
        &self,
        master_password: &[u8],
        vault_file: &std::path::Path,
        sync: crate::sync::SyncLeaveResult,
    ) -> crate::sync::RemovalOutcome {
        let vault = match self.with_core(|core| core.delete_local_vault(master_password)) {
            Ok(()) => crate::sync::VaultRemoval::Removed,
            Err(_) if vault_file.exists() => crate::sync::VaultRemoval::Kept,
            Err(_) => crate::sync::VaultRemoval::LeftoverFiles,
        };
        crate::sync::RemovalOutcome { sync, vault }
    }
}

#[cfg(test)]
mod tests;
