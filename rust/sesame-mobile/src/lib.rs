#![cfg_attr(
    not(test),
    deny(clippy::unwrap_used, clippy::expect_used, clippy::panic)
)]

mod codes;
mod detail;
mod error;
#[cfg(any(test, feature = "fixtures"))]
pub mod fixtures;
mod generator;
mod health;
mod import;
mod password;
mod presence;
mod search;
mod session;
mod site;
mod target;
#[cfg(test)]
mod test_support;
mod zeroing_allocator;

pub use codes::{CodeSummary, CurrentCode};
pub use detail::{ItemDetail, ItemField, SecretSlot};
pub use error::MobileError;
pub use generator::{
    generate_passphrase, generate_password, passphrase_entropy_bits, password_entropy_bits,
    PassphraseOptions, PasswordOptions,
};
pub use health::{
    check_master_password, password_strength, FindingKind, HealthCategory, HealthItem,
    HealthReport, PolicyResult, PolicyRule, ReuseGroup, Strength,
};
pub use import::{import_vault, ImportedVault};
pub use search::{Home, ItemKind, ItemSummary};
pub use session::{LoginSummary, ReleasedLogin, VaultSession};
pub use target::FillTarget;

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
