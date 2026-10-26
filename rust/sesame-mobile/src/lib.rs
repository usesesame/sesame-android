#[cfg(any(test, feature = "fixtures"))]
pub mod fixtures;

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
