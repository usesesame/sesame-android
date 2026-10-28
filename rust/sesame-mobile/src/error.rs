use std::fmt;

#[derive(Debug, uniffi::Error)]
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
    WrongKind,
    UnknownSlot,
    EmptySlot,
    CodeUnavailable,
    Internal,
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
            Self::WrongKind => "That item is not of the kind requested.",
            Self::UnknownSlot => "That item has no such secret field.",
            Self::EmptySlot => "Nothing is saved in that field for this item.",
            Self::CodeUnavailable => "That login has no verification code.",
            Self::Internal => "Sesame hit an internal problem.",
        })
    }
}

impl std::error::Error for MobileError {}
