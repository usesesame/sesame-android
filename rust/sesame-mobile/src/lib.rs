#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

mod app_match;
mod attachments;
mod backups;
mod codes;
mod detail;
mod device_unlock;
mod drafts;
mod error;
#[cfg(any(test, feature = "fixtures"))]
pub mod fixtures;
mod folders;
mod generator;
mod health;
mod import;
mod imports;
mod lineage;
mod logins;
mod origin;
mod password;
mod presence;
mod records;
mod recovery;
mod rotation;
mod search;
mod session;
mod setup;
mod site;
mod sync;
mod target;
#[cfg(test)]
mod test_support;
mod versions;
mod write;
#[cfg(test)]
mod write_support;
mod zeroing_allocator;

pub use attachments::DocumentAttachment;
pub use backups::{BackupInspection, BackupStatus, ReplaceCase, ReplaceOutcome, SafetyCopy};
pub use codes::{CodeSummary, CurrentCode};
pub use detail::{ItemDetail, ItemField, SecretSlot};
pub use drafts::{DraftField, DraftSecret, ItemDraft};
pub use error::{MobileError, ValidationReason};
pub use folders::Folder;
pub use generator::{
    generate_passphrase, generate_password, passphrase_entropy_bits, password_entropy_bits,
    PassphraseOptions, PasswordOptions,
};
pub use health::{
    check_master_password, password_strength, FindingKind, HealthCategory, HealthItem,
    HealthReport, PolicyResult, PolicyRule, ReuseGroup, Strength,
};
pub use import::{import_pc_vault, import_vault, ImportedVault};
pub use imports::{
    import_formats, FidelityCounts, ImportAccounting, ImportFidelity, ImportFormat, ImportPreview,
    ImportReason, ImportReasonCount, ImportResult,
};
pub use origin::{web_origin, WebOrigin};
pub use recovery::RecoveryReplacementStatus;
pub use rotation::ChangedMasterPassword;
pub use search::{Home, ItemKind, ItemSummary};
pub use session::{LoginSummary, ReleasedLogin, VaultSession};
pub use setup::{create_vault, NewVault};
#[cfg(feature = "e2e")]
pub use sync::E2eConnection;
pub use sync::{
    RemovalOutcome, SyncConflictBackup, SyncConflictChoice, SyncConflictDetails,
    SyncConflictResolution, SyncConflictSide, SyncConnectionStatus, SyncDeviceProtector,
    SyncFailure, SyncHttpHeader, SyncHttpRequest, SyncHttpResponse, SyncInspection, SyncJoinStatus,
    SyncLinkStatus, SyncLocalStatus, SyncOutcome, SyncProtectionError, SyncRestoreResult,
    SyncRunStatus, SyncService, SyncTakeKeyResult, SyncTransport, SyncTransportError, VaultRemoval,
};
pub use target::FillTarget;
pub use versions::{HistoryEntry, VersionOperation};
pub use write::TrashEntry;

uniffi::setup_scaffolding!();

#[uniffi::export]
pub fn core_api_version() -> u32 {
    sesame_core::CORE_API_VERSION
}

#[cfg(test)]
mod tests {
    use super::core_api_version;

    #[test]
    fn reports_the_core_api_version() {
        assert_eq!(core_api_version(), sesame_core::CORE_API_VERSION);
        assert!(core_api_version() >= 1);
    }
}
