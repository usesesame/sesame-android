use std::path::{Component, Path, PathBuf};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::{atomic_replace, MAX_VAULT_FILE_BYTES};
use zeroize::Zeroizing;

use crate::backups::write_baseline;
use crate::error::MobileError;
use crate::password::password_text;

const VAULT_EXTENSION: &str = ".sesame";

#[derive(uniffi::Record)]
pub struct ImportedVault {
    pub vault_name: String,
    pub login_count: u64,
}

pub(crate) fn destination_path(destination: &str) -> Result<PathBuf, MobileError> {
    let path = PathBuf::from(destination);
    let has_vault_name = path
        .file_name()
        .and_then(|name| name.to_str())
        .is_some_and(|name| name.len() > VAULT_EXTENSION.len() && name.ends_with(VAULT_EXTENSION));
    let climbs = path
        .components()
        .any(|component| matches!(component, Component::ParentDir));
    if path.is_absolute() && has_vault_name && !climbs {
        Ok(path)
    } else {
        Err(MobileError::InvalidInput)
    }
}

fn write_unchanged(destination: &Path, source: &[u8]) -> Result<(), MobileError> {
    atomic_replace(destination, source).map_err(|_| MobileError::StorageFailed)
}

#[uniffi::export]
pub fn import_vault(
    source: Vec<u8>,
    master_password: Vec<u8>,
    destination: String,
) -> Result<ImportedVault, MobileError> {
    let master_password = Zeroizing::new(master_password);
    let secret = password_text(&master_password)?;
    if source.is_empty() || source.len() as u64 > MAX_VAULT_FILE_BYTES {
        return Err(MobileError::InvalidInput);
    }
    let destination = destination_path(&destination)?;
    let opened = VaultLoader::load(&source, Credential::MasterPassword(secret))
        .map_err(|_| MobileError::UnlockFailed)?;
    let imported = ImportedVault {
        vault_name: opened.payload.vault_name.clone(),
        login_count: opened.payload.entries.len() as u64,
    };
    let vault_id = opened.payload.vault_id.clone();
    let revision = opened.payload.revision;
    drop(opened);
    write_unchanged(&destination, &source)?;
    let _ = write_baseline(&destination, vault_id.as_deref(), revision);
    Ok(imported)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fixtures::FIXTURE_PASSWORD;
    use crate::test_support::{fixture_bytes, TestDir};

    fn password() -> Vec<u8> {
        FIXTURE_PASSWORD.as_bytes().to_vec()
    }

    fn destination(directory: &TestDir) -> String {
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned()
    }

    #[test]
    fn imports_a_readable_vault_unchanged() {
        let directory = TestDir::new();
        let path = destination(&directory);
        let imported = import_vault(fixture_bytes().to_vec(), password(), path.clone());
        let imported = imported.expect("import succeeds");
        assert_eq!(imported.vault_name, crate::fixtures::FIXTURE_VAULT_NAME);
        assert_eq!(imported.login_count, 3);
        assert_eq!(std::fs::read(path).expect("written file"), fixture_bytes());
    }

    #[test]
    fn a_wrong_password_leaves_an_existing_file_byte_identical() {
        let directory = TestDir::new();
        let path = destination(&directory);
        std::fs::write(&path, b"existing fictional bytes").expect("existing file");
        let result = import_vault(
            fixture_bytes().to_vec(),
            b"fictional wrong password".to_vec(),
            path.clone(),
        );
        assert!(matches!(result, Err(MobileError::UnlockFailed)));
        assert_eq!(
            std::fs::read(&path).expect("file"),
            b"existing fictional bytes"
        );
        assert_eq!(directory.file_count(), 1);
    }

    #[test]
    fn a_truncated_file_is_refused_and_leaves_the_destination_alone() {
        let directory = TestDir::new();
        let path = destination(&directory);
        std::fs::write(&path, b"existing fictional bytes").expect("existing file");
        let bytes = fixture_bytes();
        for length in [1, bytes.len() / 2, bytes.len() - 1] {
            let result = import_vault(bytes[..length].to_vec(), password(), path.clone());
            assert!(matches!(result, Err(MobileError::UnlockFailed)), "{length}");
        }
        assert_eq!(
            std::fs::read(&path).expect("file"),
            b"existing fictional bytes"
        );
    }

    #[test]
    fn a_tampered_file_is_refused() {
        let directory = TestDir::new();
        let path = destination(&directory);
        let mut bytes = fixture_bytes().to_vec();
        let middle = bytes.len() / 2;
        bytes[middle] = if bytes[middle] == b'A' { b'B' } else { b'A' };
        let result = import_vault(bytes, password(), path.clone());
        assert!(matches!(result, Err(MobileError::UnlockFailed)));
        assert!(!Path::new(&path).exists());
    }

    #[test]
    fn empty_and_oversized_sources_are_invalid_input() {
        let directory = TestDir::new();
        let path = destination(&directory);
        let empty = import_vault(Vec::new(), password(), path.clone());
        assert!(matches!(empty, Err(MobileError::InvalidInput)));
        let oversized = vec![b'{'; MAX_VAULT_FILE_BYTES as usize + 1];
        let result = import_vault(oversized, password(), path.clone());
        assert!(matches!(result, Err(MobileError::InvalidInput)));
        assert!(!Path::new(&path).exists());
    }

    #[test]
    fn bad_destinations_are_invalid_input() {
        let directory = TestDir::new();
        let folder = directory.root().to_string_lossy().into_owned();
        let climbing = format!("{folder}/../vault.sesame");
        for bad in [
            "vault.sesame".to_string(),
            "relative/vault.sesame".to_string(),
            String::new(),
            directory.path("vault.txt").to_string_lossy().into_owned(),
            directory.path(".sesame").to_string_lossy().into_owned(),
            folder.clone(),
            climbing,
        ] {
            let result = import_vault(fixture_bytes().to_vec(), password(), bad.clone());
            assert!(matches!(result, Err(MobileError::InvalidInput)), "{bad:?}");
        }
        assert_eq!(directory.file_count(), 0);
    }

    #[test]
    fn bad_passwords_are_invalid_input() {
        let directory = TestDir::new();
        let path = destination(&directory);
        let oversized = vec![b'a'; 4097];
        for bad in [Vec::new(), vec![0xff, 0xfe], oversized] {
            let result = import_vault(fixture_bytes().to_vec(), bad, path.clone());
            assert!(matches!(result, Err(MobileError::InvalidInput)));
        }
        assert_eq!(directory.file_count(), 0);
    }

    #[test]
    fn a_missing_destination_folder_is_a_storage_failure() {
        let directory = TestDir::new();
        let path = directory
            .path("missing/vault.sesame")
            .to_string_lossy()
            .into_owned();
        let result = import_vault(fixture_bytes().to_vec(), password(), path);
        assert!(matches!(result, Err(MobileError::StorageFailed)));
    }
}
