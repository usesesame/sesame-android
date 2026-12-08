mod conflict;
mod files;
mod http;
mod join;
pub(crate) mod join_kit;
mod key;
pub(crate) mod key_check;
mod leave;
mod link;
mod protector;
pub(crate) mod removal;
pub(crate) mod reseal;
mod retirement;
pub(crate) mod sealing;
pub(crate) mod transfer;
pub(crate) mod upgrade;

use std::fmt;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::Duration;

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_sync::coordinator::Coordinator;
use sesame_sync::server_address::ServerAddress;
#[cfg(feature = "e2e")]
use zeroize::Zeroize;
use zeroize::Zeroizing;

use crate::session::VaultSession;

pub(crate) use http::CallProblem;

const KEY_INVALIDATED_MESSAGE: &str = "sesame-sync-key-invalidated";
const SERVICE_RESPONSE_LIMIT: i64 = 64 * 1024;
pub(crate) const SYNC_TOO_LARGE_MESSAGE: &str =
    "This vault is too large to sync. Remove large attachments to make it smaller, then try again.";
pub(crate) const SYNC_LINK_ENDED_MESSAGE: &str = "This phone is no longer linked to your Sesame account. Link it again in Sync with a new one-time code.";
const SYNC_KEY_CHANGE_UNFINISHED_MESSAGE: &str = "A vault key change on this phone is not finished, and its new recovery kit has not been shown yet. Sesame kept the kit. Finish the key change to see it.";
pub(crate) const SYNC_OTHER_VAULT_MESSAGE: &str = "The vault on this phone is not the vault this phone joined in Sync, so Sesame stopped syncing and sent nothing. Remove Sync on this phone and join again to sync this vault.";
pub(crate) const SYNC_OTHER_KEY_MESSAGE: &str = "The vault on this phone is not sealed with the Sync key the other devices use, so Sesame stopped syncing and sent nothing. The vault on this phone stays as it is. Remove Sync on this phone and join again with a new code, and Sesame keeps this phone's vault under Safety copies in Backups when you join. Restoring that copy replaces the whole vault on this phone and does not add its items to the joined vault, and the next Sync check then replaces the vault on the other devices with that copy.";
pub(crate) const SYNC_DATA_UNOPENABLE_MESSAGE: &str = "Sesame could not open the synced data, so it did not change the vault on this phone and sent nothing. Try again later.";
pub(crate) const SYNC_HISTORY_NOT_KEPT_MESSAGE: &str = "Sesame could not check the changes this phone missed, because the Sync server sent no history for them, so it applied nothing and stopped syncing on this phone. Remove Sync on this phone and join again with a new code.";
pub(crate) const SYNC_KEYS_UNUSABLE_MESSAGE: &str = "This phone's Sync keys do not match this vault or were made by an older Sesame, so Sesame stopped syncing and sent nothing. Remove Sync on this phone and join again with a new code.";
pub(crate) const SYNC_WAITING_FOR_NEW_KEY_MESSAGE: &str = "The newest synced version was saved with the old vault key. Sesame will catch up when a device with the new key syncs.";
pub(crate) const SYNC_JOIN_OVERTAKEN_MESSAGE: &str = "Another device changed the vault key while this phone was joining, so this join cannot finish. Stop joining with the master password, then join again with a new code.";
pub(crate) const SYNC_LINK_NOT_SAVED_MESSAGE: &str = "The server accepted the one-time code, but Sesame could not save the link on this phone, so nothing was kept. Get a new code and link again.";

pub(crate) fn holds_sync_files(inner: &Inner) -> bool {
    files::holds_sync_files(&inner.dir)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SyncOutcome {
    UpToDate,
    Pulled,
    Pushed,
    Conflict,
    NeedsNewKey,
    Offline,
    ServerRefused,
    IncompatibleVersion,
    LeftOrRemoved,
    ForkAlarm,
    IdentityLost,
    TryLater,
    TooLarge,
    LinkEnded,
    OtherVault,
    OtherKey,
    KeysUnusable,
    HistoryNotKept,
    WaitingForNewKey,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncRunStatus {
    pub outcome: SyncOutcome,
    pub enrolled: bool,
    pub revision: u64,
    pub vault_epoch: u64,
    pub device_count: u32,
    pub last_confirmed_at: Option<u64>,
    pub peer_confirmed_at: Option<u64>,
    pub alarm: Option<String>,
    pub retry_after_secs: Option<u64>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncLinkStatus {
    pub device_name: String,
    pub server_address: String,
    pub server_name: Option<String>,
    pub server_fingerprint: Option<String>,
    pub expires_at: Option<u64>,
    pub sync_available: bool,
    pub official: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncConnectionStatus {
    pub connected: bool,
    pub state: String,
    pub device_name: Option<String>,
    pub expires_at: Option<u64>,
    pub server_address: Option<String>,
    pub server_name: Option<String>,
    pub server_fingerprint: Option<String>,
    pub sync_available: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncJoinStatus {
    pub entry_count: u64,
    pub revision: u64,
    pub recovery_kit: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncInspection {
    pub address: String,
    pub name: String,
    pub version: String,
    pub fingerprint: String,
    pub fingerprint_in_link: bool,
    pub code_in_link: bool,
    pub plain_http: bool,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SyncLeaveResult {
    NotInSync,
    Left,
    NotReached,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum VaultRemoval {
    Removed,
    Kept,
    LeftoverFiles,
    SyncNotWiped,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RemovalOutcome {
    pub sync: SyncLeaveResult,
    pub vault: VaultRemoval,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum SyncConflictChoice {
    ThisDevice,
    OtherDevice,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncConflictSide {
    pub device_label: String,
    pub revision: u64,
    pub changed_at: String,
    pub entry_count: u64,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncConflictDetails {
    pub this_device: SyncConflictSide,
    pub other_device: SyncConflictSide,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncConflictResolution {
    pub revision: u64,
    pub vault_epoch: u64,
    pub entry_count: u64,
    pub recovery_copies: Vec<String>,
    pub removed_old_copies: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncConflictBackup {
    pub name: String,
    pub side: String,
    pub revision: u64,
    pub entry_count: u64,
    pub created_at: String,
    pub readable: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncRestoreResult {
    pub revision: u64,
    pub entry_count: u64,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncTakeKeyResult {
    pub recovery_kit: String,
    pub vault_epoch: u64,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncLocalStatus {
    pub enrolled: bool,
    pub joined: bool,
    pub identity_present: bool,
}

#[derive(Debug, PartialEq, Eq, uniffi::Error)]
pub enum SyncFailure {
    NotConfigured,
    NotEnrolled,
    IdentityLost,
    Locked,
    InvalidInput,
    VaultChanged,
    Offline,
    ServerRefused,
    Incompatible,
    Fork,
    Cancelled,
    StorageFailed,
    Internal,
    TryLater,
    TooLarge,
    LinkEnded,
    LinkNotSaved,
    OtherVault,
    KeyChangeUnfinished,
    OtherKey,
    SyncedDataUnopenable,
    JoinOvertaken,
    KeysUnusable,
    HistoryNotKept,
}

impl SyncFailure {
    pub(crate) fn from_message(message: String) -> Self {
        match message.as_str() {
            KEY_INVALIDATED_MESSAGE => Self::IdentityLost,
            sesame_sync::floor::REFUSAL => Self::Incompatible,
            sesame_sync::floor::DAMAGED_REFUSAL => Self::StorageFailed,
            _ => Self::ServerRefused,
        }
    }
}

impl From<String> for SyncFailure {
    fn from(message: String) -> Self {
        Self::from_message(message)
    }
}

impl fmt::Display for SyncFailure {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(match self {
            Self::NotConfigured => "Link this phone to a Sesame account first.",
            Self::NotEnrolled => "Join a synced vault before syncing.",
            Self::IdentityLost => {
                "This phone's Sync identity can no longer be read. Leave Sync and join again."
            }
            Self::Locked => "Unlock the vault before syncing.",
            Self::InvalidInput => "Some Sync input is not valid.",
            Self::VaultChanged => "The vault changed while Sync was working. Try again.",
            Self::Offline => "Sesame Sync could not be reached.",
            Self::ServerRefused => "The Sync server refused the request.",
            Self::Incompatible => "This version of Sesame can no longer be used with Sync.",
            Self::Fork => "Your devices disagree about Sync history.",
            Self::Cancelled => "Pairing was cancelled.",
            Self::StorageFailed => "Sesame could not save Sync data.",
            Self::Internal => "Sesame hit an internal problem.",
            Self::TryLater => {
                "Sesame Sync is busy right now. Nothing changed on this phone. Try again later."
            }
            Self::TooLarge => SYNC_TOO_LARGE_MESSAGE,
            Self::LinkEnded => SYNC_LINK_ENDED_MESSAGE,
            Self::LinkNotSaved => SYNC_LINK_NOT_SAVED_MESSAGE,
            Self::OtherVault => SYNC_OTHER_VAULT_MESSAGE,
            Self::KeyChangeUnfinished => SYNC_KEY_CHANGE_UNFINISHED_MESSAGE,
            Self::OtherKey => SYNC_OTHER_KEY_MESSAGE,
            Self::SyncedDataUnopenable => SYNC_DATA_UNOPENABLE_MESSAGE,
            Self::JoinOvertaken => SYNC_JOIN_OVERTAKEN_MESSAGE,
            Self::KeysUnusable => SYNC_KEYS_UNUSABLE_MESSAGE,
            Self::HistoryNotKept => SYNC_HISTORY_NOT_KEPT_MESSAGE,
        })
    }
}

impl std::error::Error for SyncFailure {}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncHttpHeader {
    pub name: String,
    pub value: String,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncHttpRequest {
    pub method: String,
    pub url: String,
    pub headers: Vec<SyncHttpHeader>,
    pub body: Option<Vec<u8>>,
    pub max_response_bytes: i64,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SyncHttpResponse {
    pub status: i32,
    pub headers: std::collections::HashMap<String, String>,
    pub body: Vec<u8>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Error)]
pub enum SyncTransportError {
    Offline,
    Timeout,
    TooLarge,
    Refused,
    Tls,
    InvalidRequest,
}

impl fmt::Display for SyncTransportError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(match self {
            Self::Offline => "offline",
            Self::Timeout => "timeout",
            Self::TooLarge => "response too large",
            Self::Refused => "connection refused",
            Self::Tls => "tls failure",
            Self::InvalidRequest => "invalid request",
        })
    }
}

impl std::error::Error for SyncTransportError {}

#[uniffi::export(with_foreign)]
pub trait SyncTransport: Send + Sync {
    fn execute(&self, request: SyncHttpRequest) -> Result<SyncHttpResponse, SyncTransportError>;
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Error)]
pub enum SyncProtectionError {
    KeyInvalidated,
    Unavailable,
    Malformed,
    UnsupportedVersion,
    Tampered,
}

impl fmt::Display for SyncProtectionError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(match self {
            Self::KeyInvalidated => "key invalidated",
            Self::Unavailable => "protection unavailable",
            Self::Malformed => "malformed protected data",
            Self::UnsupportedVersion => "unsupported protection version",
            Self::Tampered => "protection authentication failed",
        })
    }
}

impl std::error::Error for SyncProtectionError {}

#[uniffi::export(with_foreign)]
pub trait SyncDeviceProtector: Send + Sync {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError>;

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError>;

    fn ensure_available(&self) -> Result<(), SyncProtectionError>;

    fn create_key(&self) -> Result<(), SyncProtectionError>;

    fn delete_key(&self) -> Result<bool, SyncProtectionError>;
}

pub(crate) trait Pause: Send + Sync {
    fn pause(&self, duration: Duration);
}

struct ThreadPause;

impl Pause for ThreadPause {
    fn pause(&self, duration: Duration) {
        std::thread::sleep(duration);
    }
}

pub(crate) struct Inner {
    pub(crate) dir: PathBuf,
    pub(crate) app_version: String,
    pub(crate) official_address: ServerAddress,
    pub(crate) official_key: String,
    pub(crate) transport: Arc<dyn SyncTransport>,
    pub(crate) protector: Arc<dyn SyncDeviceProtector>,
    pub(crate) coordinator: Coordinator,
    pub(crate) join_cancel: AtomicBool,
    pub(crate) pause: Arc<dyn Pause>,
    pub(crate) retirement: Arc<retirement::Retirement>,
    pub(crate) kit_marks: std::sync::Mutex<()>,
    #[cfg(feature = "e2e")]
    pub(crate) e2e: bool,
}

#[cfg(feature = "e2e")]
pub(crate) fn skips_capabilities(inner: &Inner) -> bool {
    inner.e2e
}

#[cfg(not(feature = "e2e"))]
pub(crate) fn skips_capabilities(_inner: &Inner) -> bool {
    false
}

impl Inner {
    pub(crate) fn run_transport(&self) -> Arc<dyn SyncTransport> {
        Arc::new(retirement::RetirableTransport {
            inner: Arc::clone(&self.transport),
            retirement: Arc::clone(&self.retirement),
        })
    }

    pub(crate) fn official_pin(
        &self,
    ) -> Result<sesame_sync::server_trust::CustomServerPin, SyncFailure> {
        let raw = URL_SAFE_NO_PAD
            .decode(&self.official_key)
            .map_err(|_| SyncFailure::NotConfigured)?;
        if raw.len() != 32 {
            return Err(SyncFailure::NotConfigured);
        }
        Ok(sesame_sync::server_trust::CustomServerPin {
            instance_id: "official".to_string(),
            name: "Sesame".to_string(),
            capability_key_id: "official".to_string(),
            capability_public_key: self.official_key.clone(),
            fingerprint: sesame_sync::server_address::fingerprint_of_public_key(&raw),
        })
    }

    pub(crate) fn refused_to_failure(&self, problem: CallProblem) -> SyncFailure {
        match problem {
            CallProblem::Offline => SyncFailure::Offline,
            CallProblem::TryLater(_) => SyncFailure::TryLater,
            CallProblem::VaultTooLarge | CallProblem::StorageFull => SyncFailure::TooLarge,
            CallProblem::LinkEnded => SyncFailure::LinkEnded,
            CallProblem::Incompatible(_) => SyncFailure::Incompatible,
            CallProblem::Removed => SyncFailure::IdentityLost,
            CallProblem::NotActivated => SyncFailure::ServerRefused,
            CallProblem::NotFound => SyncFailure::NotEnrolled,
            CallProblem::TooLarge => SyncFailure::ServerRefused,
            CallProblem::Conflict => SyncFailure::ServerRefused,
            CallProblem::Refused(_) | CallProblem::Rejected => SyncFailure::ServerRefused,
        }
    }
}

#[derive(uniffi::Object)]
pub struct SyncService {
    inner: Arc<Inner>,
}

impl SyncService {
    pub(crate) fn inner(&self) -> &Inner {
        &self.inner
    }

    pub(crate) fn shared_inner(&self) -> Arc<Inner> {
        Arc::clone(&self.inner)
    }

    fn build(
        sync_dir: String,
        app_version: String,
        official_server_url: String,
        official_capability_key: String,
        transport: Arc<dyn SyncTransport>,
        protector: Arc<dyn SyncDeviceProtector>,
        pause: Arc<dyn Pause>,
    ) -> Result<Arc<Self>, SyncFailure> {
        let dir = PathBuf::from(sync_dir);
        if !dir.is_absolute() {
            return Err(SyncFailure::InvalidInput);
        }
        std::fs::create_dir_all(&dir).map_err(|_| SyncFailure::StorageFailed)?;
        let address = ServerAddress::parse(&official_server_url)?;
        if address.is_plain_http() {
            return Err(SyncFailure::InvalidInput);
        }
        let key = official_capability_key.trim();
        let raw = URL_SAFE_NO_PAD
            .decode(key)
            .map_err(|_| SyncFailure::InvalidInput)?;
        if raw.len() != 32 {
            return Err(SyncFailure::InvalidInput);
        }
        if sesame_sync::version::parse(&app_version).is_none() {
            return Err(SyncFailure::InvalidInput);
        }
        let retirement = Arc::new(retirement::Retirement::default());
        let transport: Arc<dyn SyncTransport> = Arc::new(retirement::DeadlineTransport {
            inner: transport,
            retirement: Arc::clone(&retirement),
        });
        let protector: Arc<dyn SyncDeviceProtector> = Arc::new(retirement::RetirableProtector {
            inner: protector,
            retirement: Arc::clone(&retirement),
        });
        Ok(Arc::new(Self {
            inner: Arc::new(Inner {
                dir,
                app_version,
                official_address: address,
                official_key: key.to_string(),
                transport,
                protector,
                coordinator: Coordinator::new(),
                join_cancel: AtomicBool::new(false),
                pause,
                retirement,
                kit_marks: std::sync::Mutex::new(()),
                #[cfg(feature = "e2e")]
                e2e: false,
            }),
        }))
    }
}

#[cfg(feature = "e2e")]
pub struct E2eConnection {
    pub origin: String,
    pub token: String,
    pub instance_key: String,
    pub device_id: String,
    pub device_name: String,
}

#[cfg(feature = "e2e")]
impl SyncService {
    pub fn new_for_e2e(
        sync_dir: String,
        app_version: String,
        connection: E2eConnection,
        transport: Arc<dyn SyncTransport>,
        protector: Arc<dyn SyncDeviceProtector>,
    ) -> Result<Arc<Self>, SyncFailure> {
        let dir = PathBuf::from(sync_dir);
        if !dir.is_absolute() {
            return Err(SyncFailure::InvalidInput);
        }
        std::fs::create_dir_all(&dir).map_err(|_| SyncFailure::StorageFailed)?;
        let address = ServerAddress::parse(&connection.origin)?;
        if !address.is_loopback() {
            return Err(SyncFailure::InvalidInput);
        }
        let key = connection.instance_key.trim();
        let raw = URL_SAFE_NO_PAD
            .decode(key)
            .map_err(|_| SyncFailure::InvalidInput)?;
        if raw.len() != 32 {
            return Err(SyncFailure::InvalidInput);
        }
        if sesame_sync::version::parse(&app_version).is_none() {
            return Err(SyncFailure::InvalidInput);
        }
        let device = connection.device_id.trim();
        if device.is_empty() {
            return Err(SyncFailure::InvalidInput);
        }
        let name = link::validate_device_name(&connection.device_name)?;
        let retirement = Arc::new(retirement::Retirement::default());
        let transport: Arc<dyn SyncTransport> = Arc::new(retirement::DeadlineTransport {
            inner: transport,
            retirement: Arc::clone(&retirement),
        });
        let protector: Arc<dyn SyncDeviceProtector> = Arc::new(retirement::RetirableProtector {
            inner: protector,
            retirement: Arc::clone(&retirement),
        });
        let service = Arc::new(Self {
            inner: Arc::new(Inner {
                dir,
                app_version,
                official_address: address,
                official_key: key.to_string(),
                transport,
                protector,
                coordinator: Coordinator::new(),
                join_cancel: AtomicBool::new(false),
                pause: Arc::new(ThreadPause),
                retirement,
                kit_marks: std::sync::Mutex::new(()),
                e2e: true,
            }),
        });
        let file = sesame_core::types::ServiceConnectionFile {
            format_version: sesame_core::SERVICE_CONNECTION_FORMAT_VERSION,
            api_base_url: service.inner.official_address.as_str().to_string(),
            protected_token: String::new(),
            device_id: device.to_string(),
            device_name: name,
            expires_at: None,
            custom_server: None,
        };
        let mut token = connection.token;
        let result = files::write_connection(&service.inner, file, token.as_bytes().to_vec());
        token.zeroize();
        result?;
        Ok(service)
    }
}

#[uniffi::export]
impl SyncService {
    #[uniffi::constructor]
    pub fn new(
        sync_dir: String,
        app_version: String,
        official_server_url: String,
        official_capability_key: String,
        transport: Arc<dyn SyncTransport>,
        protector: Arc<dyn SyncDeviceProtector>,
    ) -> Result<Arc<Self>, SyncFailure> {
        Self::build(
            sync_dir,
            app_version,
            official_server_url,
            official_capability_key,
            transport,
            protector,
            Arc::new(ThreadPause),
        )
    }

    pub fn link_official(
        &self,
        code: String,
        device_name: String,
    ) -> Result<SyncLinkStatus, SyncFailure> {
        link::link_official(&self.inner, &code, &device_name)
    }

    pub fn inspect_custom_server(&self, input: String) -> Result<SyncInspection, SyncFailure> {
        link::inspect_custom_server(&self.inner, &input)
    }

    pub fn link_custom_server(
        &self,
        input: String,
        code: String,
        confirmed_fingerprint: String,
        device_name: String,
    ) -> Result<SyncLinkStatus, SyncFailure> {
        link::link_custom_server(
            &self.inner,
            &input,
            &code,
            &confirmed_fingerprint,
            &device_name,
        )
    }

    pub fn local_status(&self) -> SyncLocalStatus {
        files::local_status(&self.inner)
    }

    pub fn connection_status(&self) -> Result<SyncConnectionStatus, SyncFailure> {
        link::connection_status(&self.inner)
    }

    pub fn refresh_connection_status(&self) -> Result<SyncConnectionStatus, SyncFailure> {
        link::refresh_connection_status(&self.inner)
    }

    pub fn unlink(&self) -> Result<bool, SyncFailure> {
        key::refuse_while_kit_unseen(&self.inner)?;
        link::unlink(&self.inner)
    }

    pub fn cancel_join(&self) {
        self.inner.join_cancel.store(true, Ordering::SeqCst);
    }

    pub fn join_with_code(
        &self,
        session: Arc<VaultSession>,
        code: String,
        device_name: String,
        master_password: Vec<u8>,
        keep_recovery_kit: Option<Vec<u8>>,
    ) -> Result<SyncJoinStatus, SyncFailure> {
        self.inner.join_cancel.store(false, Ordering::SeqCst);
        let _ = session.with_core(|core| {
            core.sync = Some(self.shared_inner());
            Ok(())
        });
        let master_password = Zeroizing::new(master_password);
        let keep_recovery_kit = keep_recovery_kit.map(Zeroizing::new);
        join::join_with_code(
            &self.inner,
            &session,
            &code,
            &device_name,
            &master_password,
            keep_recovery_kit.as_deref().map(Vec::as_slice),
        )
    }

    pub fn sync_now(&self, session: Arc<VaultSession>) -> Result<SyncRunStatus, SyncFailure> {
        transfer::sync_now(&self.inner, &session)
    }

    pub fn sync_conflict_details(
        &self,
        session: Arc<VaultSession>,
    ) -> Result<SyncConflictDetails, SyncFailure> {
        conflict::conflict_details(&self.inner, &session)
    }

    pub fn sync_resolve_conflict(
        &self,
        session: Arc<VaultSession>,
        keep: SyncConflictChoice,
    ) -> Result<SyncConflictResolution, SyncFailure> {
        conflict::resolve_conflict(&self.inner, &session, keep)
    }

    pub fn sync_list_conflict_backups(
        &self,
        session: Arc<VaultSession>,
    ) -> Result<Vec<SyncConflictBackup>, SyncFailure> {
        conflict::list_backups(&self.inner, &session)
    }

    pub fn sync_restore_conflict_backup(
        &self,
        session: Arc<VaultSession>,
        name: String,
    ) -> Result<SyncRestoreResult, SyncFailure> {
        conflict::restore_backup(&self.inner, &session, &name)
    }

    pub fn sync_take_new_key(
        &self,
        session: Arc<VaultSession>,
        master_password: Vec<u8>,
    ) -> Result<SyncTakeKeyResult, SyncFailure> {
        key::take_new_key(&self.inner, &session, &master_password)
    }

    pub fn sync_pending_recovery_kit(
        &self,
        session: Arc<VaultSession>,
    ) -> Result<Option<SyncTakeKeyResult>, SyncFailure> {
        key::pending_recovery_kit(&self.inner, &session)
    }

    pub fn sync_acknowledge_recovery_kit(
        &self,
        session: Arc<VaultSession>,
    ) -> Result<(), SyncFailure> {
        key::acknowledge_recovery_kit(&self.inner, &session)
    }

    pub fn leave(
        &self,
        session: Arc<VaultSession>,
        master_password: Vec<u8>,
    ) -> Result<bool, SyncFailure> {
        key::refuse_while_kit_unseen(&self.inner)?;
        leave::leave(&self.inner, &session, &master_password)
    }
}

#[cfg(test)]
mod tests;

#[cfg(all(test, not(feature = "e2e")))]
mod entry_point_absence_tests {
    #[test]
    fn app_builds_do_not_enable_the_e2e_entry_point() {
        const E2E_ENABLED: bool = cfg!(feature = "e2e");
        const _: () = assert!(!E2E_ENABLED);
        assert!(!include_str!("../../../../scripts/build-rust.sh").contains("e2e"));
    }
}
