use std::path::{Component, Path, PathBuf};

use sesame_core::loader::{Credential, LoadFailure, VaultLoader};
use sesame_core::{atomic_replace, MAX_VAULT_FILE_BYTES};
use zeroize::Zeroizing;

use crate::backups::{valid_vault_id, write_baseline};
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

fn destination_absent(destination: &Path) -> Result<(), MobileError> {
    match std::fs::symlink_metadata(destination) {
        Ok(_) => Err(MobileError::DestinationExists),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(MobileError::StorageFailed),
    }
}

struct AuthenticatedImport {
    imported: ImportedVault,
    vault_id: Option<String>,
    revision: u64,
}

fn authenticate_import(source: &[u8], secret: &str) -> Result<AuthenticatedImport, MobileError> {
    let opened =
        VaultLoader::load(source, Credential::MasterPassword(secret)).map_err(|failure| {
            match failure {
                LoadFailure::NewerFormat { .. } => MobileError::BackupNewerFormat,
                _ => MobileError::UnlockFailed,
            }
        })?;
    Ok(AuthenticatedImport {
        imported: ImportedVault {
            vault_name: opened.payload.vault_name.clone(),
            login_count: opened.payload.entries.len() as u64,
        },
        vault_id: opened.payload.vault_id.clone(),
        revision: opened.payload.revision,
    })
}

fn install_import(
    source: &[u8],
    destination: &Path,
    authenticated: AuthenticatedImport,
) -> Result<ImportedVault, MobileError> {
    write_unchanged(destination, source)?;
    let _ = write_baseline(
        destination,
        authenticated.vault_id.as_deref(),
        authenticated.revision,
    );
    Ok(authenticated.imported)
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
    let authenticated = authenticate_import(&source, secret)?;
    install_import(&source, &destination, authenticated)
}

#[uniffi::export]
pub fn import_pc_vault(
    source: Vec<u8>,
    master_password: Vec<u8>,
    destination: String,
    expected_vault_id: String,
) -> Result<ImportedVault, MobileError> {
    let source = Zeroizing::new(source);
    let master_password = Zeroizing::new(master_password);
    if !valid_vault_id(&expected_vault_id) {
        return Err(MobileError::InvalidInput);
    }
    let secret = password_text(&master_password)?;
    if source.is_empty() || source.len() as u64 > MAX_VAULT_FILE_BYTES {
        return Err(MobileError::InvalidInput);
    }
    let destination = destination_path(&destination)?;
    let authenticated = authenticate_import(&source, secret)?;
    if authenticated.vault_id.as_deref() != Some(expected_vault_id.as_str()) {
        return Err(MobileError::PcVaultMismatch);
    }
    destination_absent(&destination)?;
    install_import(&source, &destination, authenticated)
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

    fn vault_id(bytes: &[u8]) -> String {
        VaultLoader::load(bytes, Credential::MasterPassword(FIXTURE_PASSWORD))
            .expect("candidate authenticates")
            .payload
            .vault_id
            .clone()
            .expect("vault id")
    }

    fn assert_no_baseline_or_backups(path: &Path) {
        assert!(!crate::backups::baseline_path(path)
            .expect("baseline path")
            .exists());
        let folder = path.parent().expect("folder");
        assert!(!folder.join("backups").exists());
        assert!(!folder.join("restore-staging").exists());
    }

    #[test]
    fn pc_import_installs_the_expected_binding_and_baseline() {
        let directory = TestDir::new();
        let destination = destination(&directory);
        let path = Path::new(&destination);
        let candidate = directory.path("candidate.sesame");
        std::fs::write(&candidate, fixture_bytes()).expect("candidate");
        let expected = vault_id(fixture_bytes());
        let imported = import_pc_vault(
            fixture_bytes().to_vec(),
            password(),
            destination.clone(),
            expected.clone(),
        )
        .expect("import");
        assert_eq!(imported.vault_name, crate::fixtures::FIXTURE_VAULT_NAME);
        assert_eq!(imported.login_count, 3);
        assert_eq!(std::fs::read(path).expect("vault"), fixture_bytes());
        assert_eq!(
            std::fs::read(&candidate).expect("candidate"),
            fixture_bytes()
        );
        let baseline =
            std::fs::read_to_string(crate::backups::baseline_path(path).expect("baseline path"))
                .expect("baseline");
        assert_eq!(baseline.lines().next(), Some(expected.as_str()));
    }

    #[test]
    fn pc_import_refuses_a_different_authenticated_binding() {
        let directory = TestDir::new();
        let destination = destination(&directory);
        let path = Path::new(&destination);
        let candidate = directory.path("candidate.sesame");
        std::fs::write(&candidate, fixture_bytes()).expect("candidate");
        let result = import_pc_vault(
            fixture_bytes().to_vec(),
            password(),
            destination.clone(),
            "fictional-other-vault-id".to_string(),
        );
        assert!(matches!(result, Err(MobileError::PcVaultMismatch)));
        assert!(!path.exists());
        assert_no_baseline_or_backups(path);
        assert_eq!(
            std::fs::read(&candidate).expect("candidate"),
            fixture_bytes()
        );
    }

    #[test]
    fn pc_import_refuses_bad_credentials_and_unreadable_sources() {
        let directory = TestDir::new();
        let destination = destination(&directory);
        let path = Path::new(&destination);
        let candidate = directory.path("candidate.sesame");
        std::fs::write(&candidate, fixture_bytes()).expect("candidate");
        let expected = vault_id(fixture_bytes());
        let bytes = fixture_bytes();
        let attempts = [
            (
                bytes.to_vec(),
                b"fictional wrong password".to_vec(),
                MobileError::UnlockFailed,
            ),
            (Vec::new(), password(), MobileError::InvalidInput),
            (
                vec![b'{'; MAX_VAULT_FILE_BYTES as usize + 1],
                password(),
                MobileError::InvalidInput,
            ),
            (
                b"not a vault".to_vec(),
                password(),
                MobileError::UnlockFailed,
            ),
            (
                bytes[..bytes.len() / 2].to_vec(),
                password(),
                MobileError::UnlockFailed,
            ),
        ];
        for (source, secret, expected_error) in attempts {
            let result = import_pc_vault(source, secret, destination.clone(), expected.clone());
            let error = match result {
                Err(error) => error,
                Ok(_) => panic!("import must fail"),
            };
            assert_eq!(error, expected_error);
            assert!(!path.exists());
            assert_no_baseline_or_backups(path);
            assert_eq!(
                std::fs::read(&candidate).expect("candidate"),
                fixture_bytes()
            );
        }
    }

    #[test]
    fn pc_import_refuses_malformed_expected_ids() {
        let directory = TestDir::new();
        let destination = destination(&directory);
        let path = Path::new(&destination);
        let candidate = directory.path("candidate.sesame");
        std::fs::write(&candidate, fixture_bytes()).expect("candidate");
        for expected in [
            String::new(),
            "\n".to_string(),
            "fictional\nvault".to_string(),
            "x".repeat(129),
        ] {
            let result = import_pc_vault(
                fixture_bytes().to_vec(),
                password(),
                destination.clone(),
                expected.clone(),
            );
            let error = match result {
                Err(error) => error,
                Ok(_) => panic!("import must fail"),
            };
            assert_eq!(error, MobileError::InvalidInput, "{expected:?}");
            assert!(!path.exists());
            assert_no_baseline_or_backups(path);
        }
        assert_eq!(
            std::fs::read(&candidate).expect("candidate"),
            fixture_bytes()
        );
    }

    #[test]
    fn pc_import_refuses_an_existing_destination_unchanged() {
        let directory = TestDir::new();
        let destination = destination(&directory);
        let path = Path::new(&destination);
        let candidate = directory.path("candidate.sesame");
        std::fs::write(&candidate, fixture_bytes()).expect("candidate");
        std::fs::write(path, b"existing fictional bytes").expect("existing");
        let expected = vault_id(fixture_bytes());
        let result = import_pc_vault(
            fixture_bytes().to_vec(),
            password(),
            destination.clone(),
            expected.clone(),
        );
        assert!(matches!(result, Err(MobileError::DestinationExists)));
        assert_eq!(
            std::fs::read(path).expect("destination"),
            b"existing fictional bytes"
        );
        assert_no_baseline_or_backups(path);
        assert_eq!(
            std::fs::read(&candidate).expect("candidate"),
            fixture_bytes()
        );

        #[cfg(unix)]
        {
            let link = directory.path("linked.sesame");
            std::os::unix::fs::symlink(directory.path("missing.sesame"), &link)
                .expect("dangling link");
            let result = import_pc_vault(
                fixture_bytes().to_vec(),
                password(),
                link.to_string_lossy().into_owned(),
                expected,
            );
            assert!(matches!(result, Err(MobileError::DestinationExists)));
            assert!(std::fs::symlink_metadata(&link).expect("link").is_symlink());
        }
    }
}
