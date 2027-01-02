use std::fmt;

use sesame_core::backup::VAULT_FILE_DAMAGED;
use sesame_core::storage::{MAX_ITEM_TAG_LENGTH, VAULT_CHANGED_ON_DISK};
use sesame_core::VAULT_SIZE_LIMIT_MESSAGE;

use crate::health::PolicyRule;
use crate::setup::policy_message;

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ValidationReason {
    Required,
    TooLong,
    TooMany,
    Invalid,
    Unknown,
    Duplicate,
    FolderMissing,
    KindMismatch,
    VaultFull,
}

#[derive(Debug, PartialEq, Eq, uniffi::Error)]
pub enum MobileError {
    InvalidInput,
    UnlockFailed,
    StorageFailed,
    Locked,
    ItemNotFound,
    ReleaseRefused,
    TooManyPendingReleases,
    PresenceRequired,
    PresenceCooldown,
    PasswordIncorrect,
    DeviceKeyStale,
    WrongKind,
    UnknownSlot,
    EmptySlot,
    CodeUnavailable,
    DestinationExists,
    PolicyFailed {
        rule: PolicyRule,
    },
    WrongRecoveryKit,
    SetupAlreadyComplete,
    SetupNotResumable,
    Internal,
    RevisionConflict,
    IdTaken,
    RecoveryKitRequired,
    CurrentPasswordRequired,
    RecoveryClockUnavailable,
    RecoveryRequestInvalid,
    RecoveryNotReady,
    BackupUnreadable,
    BackupWrongSecret,
    BackupNewerFormat,
    BackupNotUpgradable,
    BackupStale,
    BackupCaseMismatch,
    SyncStale,
    PcVaultMismatch,
    SafetyCopyNotFound,
    ImportUnknownFormat,
    ImportTooLarge,
    ImportParseFailed,
    ImportStale,
    ImportVaultDamaged,
    KeepassWrongPassword,
    KeepassRefused {
        explanation: String,
    },
    VaultNewerFormat,
    UpgradeNotSaved,
    VaultDamaged,
    VaultUnreadable,
    VaultChangedOnDisk,
    Validation {
        reason: ValidationReason,
        key: String,
    },
}

impl MobileError {
    pub(crate) fn invalid(reason: ValidationReason, field: &str) -> Self {
        Self::Validation {
            reason,
            key: field.to_string(),
        }
    }
}

impl fmt::Display for MobileError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(match self {
            Self::InvalidInput => "The input is not valid.",
            Self::UnlockFailed => "Sesame could not unlock the vault.",
            Self::StorageFailed => "Sesame could not write the vault file.",
            Self::Locked => "The vault is locked.",
            Self::ItemNotFound => "That login is not available.",
            Self::ReleaseRefused => "The login was not released.",
            Self::TooManyPendingReleases => "Too many requests are waiting.",
            Self::PresenceRequired => "Enter your master password to continue.",
            Self::PresenceCooldown => "Too many attempts. Wait a moment and try again.",
            Self::PasswordIncorrect => "That master password does not open this vault.",
            Self::DeviceKeyStale => "The saved unlock key no longer opens this vault.",
            Self::WrongKind => "That item is not of the kind requested.",
            Self::UnknownSlot => "That item has no such secret field.",
            Self::EmptySlot => "Nothing is saved in that field for this item.",
            Self::CodeUnavailable => "That login has no verification code.",
            Self::DestinationExists => "A vault already exists in that place.",
            Self::PolicyFailed { rule } => policy_message(*rule),
            Self::WrongRecoveryKit => "That recovery kit is not correct.",
            Self::SetupAlreadyComplete => "This vault has already finished recovery setup.",
            Self::SetupNotResumable => "This unfinished vault cannot restart setup.",
            Self::Internal => "Sesame hit an internal problem.",
            Self::RevisionConflict => "The item changed since it was opened.",
            Self::IdTaken => "An item with that id already exists.",
            Self::RecoveryKitRequired => "Enter your recovery kit to change the master password.",
            Self::CurrentPasswordRequired => "Enter your current master password to change it.",
            Self::RecoveryClockUnavailable => {
                "Sesame could not read the phone's time since reboot."
            }
            Self::RecoveryRequestInvalid => {
                "Cancel this recovery kit request and request a new one."
            }
            Self::RecoveryNotReady => "The new recovery kit is not ready yet.",
            Self::BackupUnreadable => "That file is not a Sesame backup Sesame can read.",
            Self::BackupWrongSecret => {
                "That master password or recovery kit does not open this backup."
            }
            Self::BackupNewerFormat => "This backup needs a newer version of Sesame.",
            Self::BackupNotUpgradable => "Sesame opened this backup but could not upgrade it.",
            Self::BackupStale => "That backup is no longer waiting. Choose it again.",
            Self::BackupCaseMismatch => "The backup check changed. Check the backup again.",
            Self::SyncStale => "The vault changed while Sync was working. Try again.",
            Self::PcVaultMismatch => "That PC backup is for a different vault.",
            Self::SafetyCopyNotFound => "That safety copy is no longer on this phone.",
            Self::ImportUnknownFormat => "Choose a supported import type before selecting a file.",
            Self::ImportTooLarge => "This import file is too large for Sesame to process safely.",
            Self::ImportParseFailed => "Sesame could not read that export file.",
            Self::ImportStale => "That import is no longer pending. Choose the export file again.",
            Self::ImportVaultDamaged => VAULT_FILE_DAMAGED,
            Self::KeepassWrongPassword => WRONG_KEEPASS_PASSWORD,
            Self::KeepassRefused { explanation } => explanation,
            Self::VaultNewerFormat => "This vault needs a newer version of Sesame.",
            Self::VaultDamaged => {
                "Sesame could not open the vault file because it is damaged or in a form Sesame cannot use."
            }
            Self::VaultUnreadable => "Sesame could not read the vault file.",
            Self::VaultChangedOnDisk => VAULT_CHANGED_ON_DISK,
            Self::UpgradeNotSaved => {
                "Sesame could not keep a copy of this vault before upgrading it, so the vault was not changed."
            }
            Self::Validation { .. } => "The item did not pass validation.",
        })
    }
}

impl std::error::Error for MobileError {}

struct CoreMessage {
    text: &'static str,
    outcome: Outcome,
}

#[derive(Clone, Copy)]
enum Outcome {
    NotFound,
    IdTaken,
    ChangedOnDisk,
    ImportVaultDamaged,
    Invalid(ValidationReason, &'static str),
}

const KNOWN_CORE_MESSAGES: &[CoreMessage] = &[
    CoreMessage {
        text: "Give this login a name so you can find it again.",
        outcome: Outcome::Invalid(ValidationReason::Required, "title"),
    },
    CoreMessage {
        text: "That login name is too long.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "title"),
    },
    CoreMessage {
        text: "One of the sign-in fields is too long for Sesame to save safely.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "fields"),
    },
    CoreMessage {
        text: "Keep notes under 20,000 characters.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "notes"),
    },
    CoreMessage {
        text: "That folder identifier is invalid.",
        outcome: Outcome::Invalid(ValidationReason::Invalid, "folderId"),
    },
    CoreMessage {
        text: "There are too many backup codes, or one is too long.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "backupCodes"),
    },
    CoreMessage {
        text: "The 2FA secret is not valid. Paste a base32 secret or an otpauth:// link.",
        outcome: Outcome::Invalid(ValidationReason::Invalid, "totp"),
    },
    CoreMessage {
        text: "Enter a valid http or https website address.",
        outcome: Outcome::Invalid(ValidationReason::Invalid, "url"),
    },
    CoreMessage {
        text: "Each website address must use http or https.",
        outcome: Outcome::Invalid(ValidationReason::Invalid, "urls"),
    },
    CoreMessage {
        text: "The tag field in this import is larger than Sesame can import safely.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "tags"),
    },
    CoreMessage {
        text: "Keep folder names under 100 characters.",
        outcome: Outcome::Invalid(ValidationReason::TooLong, "name"),
    },
    CoreMessage {
        text: "Give this folder a name.",
        outcome: Outcome::Invalid(ValidationReason::Required, "name"),
    },
    CoreMessage {
        text: "A folder with that name already exists.",
        outcome: Outcome::Invalid(ValidationReason::Duplicate, "name"),
    },
    CoreMessage {
        text: "That folder no longer exists.",
        outcome: Outcome::Invalid(ValidationReason::FolderMissing, "folderId"),
    },
    CoreMessage {
        text: "Enter a tag to add.",
        outcome: Outcome::Invalid(ValidationReason::Required, "tag"),
    },
    CoreMessage {
        text: "That saved item no longer exists.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "That saved login no longer exists.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "One of the selected items no longer exists.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "That deleted item is no longer in trash.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "That version is no longer available.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "Restore the item from trash first, then choose a version to restore.",
        outcome: Outcome::NotFound,
    },
    CoreMessage {
        text: "The saved item's kind changed, so that version cannot be restored safely.",
        outcome: Outcome::Invalid(ValidationReason::KindMismatch, "kind"),
    },
    CoreMessage {
        text: "A saved item with that id already exists.",
        outcome: Outcome::IdTaken,
    },
    CoreMessage {
        text: "A saved item with that id already exists. Restore refused rather than \
                overwriting it; remove or rename the newer item first.",
        outcome: Outcome::IdTaken,
    },
    CoreMessage {
        text: VAULT_SIZE_LIMIT_MESSAGE,
        outcome: Outcome::Invalid(ValidationReason::VaultFull, "vault"),
    },
    CoreMessage {
        text: VAULT_CHANGED_ON_DISK,
        outcome: Outcome::ChangedOnDisk,
    },
    CoreMessage {
        text: VAULT_FILE_DAMAGED,
        outcome: Outcome::ImportVaultDamaged,
    },
];

pub(crate) fn known_core_error(message: &str) -> Option<MobileError> {
    if message == format!("Keep tags under {MAX_ITEM_TAG_LENGTH} characters.") {
        return Some(MobileError::invalid(ValidationReason::TooLong, "tag"));
    }
    let known = KNOWN_CORE_MESSAGES
        .iter()
        .find(|known| known.text == message)?;
    Some(match known.outcome {
        Outcome::NotFound => MobileError::ItemNotFound,
        Outcome::IdTaken => MobileError::IdTaken,
        Outcome::ChangedOnDisk => MobileError::VaultChangedOnDisk,
        Outcome::ImportVaultDamaged => MobileError::ImportVaultDamaged,
        Outcome::Invalid(reason, field) => MobileError::invalid(reason, field),
    })
}

pub(crate) fn builder_error(message: String) -> MobileError {
    known_core_error(&message).unwrap_or(MobileError::Internal)
}

const WRONG_KEEPASS_PASSWORD: &str = "That password doesn't open this database. If it also needs a key file or hardware key, remove that in KeePassXC first.";

pub(crate) fn keepass_error(explanation: String) -> MobileError {
    if explanation == WRONG_KEEPASS_PASSWORD {
        MobileError::KeepassWrongPassword
    } else {
        MobileError::KeepassRefused { explanation }
    }
}

pub(crate) fn commit_error(message: String) -> MobileError {
    known_core_error(&message).unwrap_or(MobileError::StorageFailed)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unknown_core_messages_become_internal_or_storage_failures() {
        assert_eq!(
            builder_error("a message nobody mapped".to_string()),
            MobileError::Internal
        );
        assert_eq!(
            commit_error("a message nobody mapped".to_string()),
            MobileError::StorageFailed
        );
    }

    #[test]
    fn the_size_limit_and_tag_length_messages_have_typed_errors() {
        assert_eq!(
            commit_error(VAULT_SIZE_LIMIT_MESSAGE.to_string()),
            MobileError::invalid(ValidationReason::VaultFull, "vault")
        );
        assert_eq!(
            builder_error(format!("Keep tags under {MAX_ITEM_TAG_LENGTH} characters.")),
            MobileError::invalid(ValidationReason::TooLong, "tag")
        );
    }

    #[test]
    fn every_known_message_is_listed_once() {
        for (position, known) in KNOWN_CORE_MESSAGES.iter().enumerate() {
            assert!(
                KNOWN_CORE_MESSAGES[..position]
                    .iter()
                    .all(|earlier| earlier.text != known.text),
                "{}",
                known.text
            );
        }
    }

    #[test]
    fn a_validation_error_carries_a_code_and_a_field_name_only() {
        let error = MobileError::invalid(ValidationReason::TooLong, "title");
        assert_eq!(
            format!("{error:?}"),
            "Validation { reason: TooLong, key: \"title\" }"
        );
    }
}
