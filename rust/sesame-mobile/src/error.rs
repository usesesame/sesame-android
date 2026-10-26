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
            Self::Internal => "Sesame hit an internal problem.",
        })
    }
}

impl std::error::Error for MobileError {}
