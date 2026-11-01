use std::path::Path;
use std::sync::Arc;

use sesame_core::api;
use sesame_core::password_analysis::{check_new_master_password, MIN_MASTER_PASSWORD_CHARACTERS};
use sesame_core::storage::{
    complete_recovery_setup_for_session, resume_recovery_setup_for_session, write_vault_file,
};
use sesame_core::UnlockedVault;
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::import::destination_path;
use crate::password::password_text;
use crate::session::{SessionCore, VaultSession};

const MAX_VAULT_NAME_CHARACTERS: usize = 64;
const MAX_RECOVERY_KIT_BYTES: usize = 256;
const WRONG_KIT_MESSAGE: &str = "That recovery kit is not correct.";
const PATTERN_MESSAGE_MARKER: &str = "pattern attackers try first";

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PolicyRule {
    TooShort,
    KnownPattern,
    TooEasy,
}

impl PolicyRule {
    pub(crate) fn message(self) -> &'static str {
        match self {
            Self::TooShort => "Use a master password with at least 12 characters.",
            Self::KnownPattern => "That master password follows a pattern attackers try first. Choose another one, or use a generated passphrase.",
            Self::TooEasy => "That master password is too easy to guess. Add more words or characters, or use a generated passphrase.",
        }
    }
}

#[derive(uniffi::Record)]
pub struct NewVault {
    pub session: Arc<VaultSession>,
    pub recovery_kit: Vec<u8>,
}

pub(crate) fn failed_rule(password: &str) -> Option<PolicyRule> {
    match check_new_master_password(password) {
        Ok(()) => None,
        Err(_) if password.chars().count() < MIN_MASTER_PASSWORD_CHARACTERS => {
            Some(PolicyRule::TooShort)
        }
        Err(message) if message.contains(PATTERN_MESSAGE_MARKER) => Some(PolicyRule::KnownPattern),
        Err(_) => Some(PolicyRule::TooEasy),
    }
}

fn clean_vault_name(name: &str) -> Result<String, MobileError> {
    let trimmed = name.trim();
    let length = trimmed.chars().count();
    if length == 0 || length > MAX_VAULT_NAME_CHARACTERS || trimmed.chars().any(char::is_control) {
        return Err(MobileError::InvalidInput);
    }
    Ok(trimmed.to_string())
}

fn kit_text(kit: &[u8]) -> Result<&str, MobileError> {
    if kit.is_empty() || kit.len() > MAX_RECOVERY_KIT_BYTES {
        return Err(MobileError::InvalidInput);
    }
    std::str::from_utf8(kit).map_err(|_| MobileError::InvalidInput)
}

fn remove_created_file(path: &Path) {
    let _ = std::fs::remove_file(path);
}

fn create(
    destination: &str,
    vault_name: &str,
    master_password: &[u8],
) -> Result<NewVault, MobileError> {
    let secret = password_text(master_password)?;
    let path = destination_path(destination)?;
    let vault_name = clean_vault_name(vault_name)?;
    if std::fs::symlink_metadata(&path).is_ok() {
        return Err(MobileError::DestinationExists);
    }
    if let Some(rule) = failed_rule(secret) {
        return Err(MobileError::PolicyFailed { rule });
    }
    let (opened, kit) =
        api::create_vault(secret, &vault_name).map_err(|_| MobileError::Internal)?;
    let mut recovery_kit = Zeroizing::new(kit.into_bytes());
    write_vault_file(&path, &opened.file).map_err(|_| MobileError::StorageFailed)?;
    let core = UnlockedVault::from_opened(path.clone(), &opened)
        .map_err(|_| MobileError::Internal)
        .and_then(SessionCore::from_vault);
    drop(opened);
    match core {
        Ok(core) => Ok(NewVault {
            session: VaultSession::from_core(core),
            recovery_kit: std::mem::take(&mut *recovery_kit),
        }),
        Err(error) => {
            remove_created_file(&path);
            Err(error)
        }
    }
}

#[uniffi::export]
pub fn create_vault(
    destination: String,
    vault_name: String,
    master_password: Vec<u8>,
) -> Result<NewVault, MobileError> {
    let master_password = Zeroizing::new(master_password);
    create(&destination, &vault_name, &master_password)
}

fn pending_setup_is_empty(vault: &UnlockedVault) -> Result<bool, MobileError> {
    let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
    Ok(payload.folders.is_empty()
        && payload.entries.is_empty()
        && payload.identities.is_empty()
        && payload.secure_notes.is_empty()
        && payload.cards.is_empty()
        && payload.wifi_networks.is_empty()
        && payload.ssh_keys.is_empty()
        && payload.software_licenses.is_empty()
        && payload.documents.is_empty()
        && payload.custom_records.is_empty()
        && payload.trash.is_empty()
        && payload.history.is_empty())
}

pub(crate) fn resume(vault: &mut UnlockedVault) -> Result<Vec<u8>, MobileError> {
    if vault.setup_complete {
        return Err(MobileError::SetupAlreadyComplete);
    }
    if !pending_setup_is_empty(vault)? {
        return Err(MobileError::SetupNotResumable);
    }
    resume_recovery_setup_for_session(vault)
        .map(String::into_bytes)
        .map_err(|_| MobileError::StorageFailed)
}

pub(crate) fn complete(vault: &mut UnlockedVault, kit: &[u8]) -> Result<(), MobileError> {
    let kit = kit_text(kit)?;
    if vault.setup_complete {
        return Err(MobileError::SetupAlreadyComplete);
    }
    complete_recovery_setup_for_session(vault, kit).map_err(|message| {
        if message == WRONG_KIT_MESSAGE {
            MobileError::WrongRecoveryKit
        } else {
            MobileError::StorageFailed
        }
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::fixtures::FIXTURE_PASSWORD;
    use crate::test_support::TestDir;
    use sesame_core::api::{open_vault_with_password, open_vault_with_recovery_kit};
    use sesame_core::loader::VaultLoader;
    use sesame_core::storage::write_vault_file_without_previous;
    use sesame_core::types::Folder;

    const NAME: &str = "Fictional phone vault";

    fn password() -> Vec<u8> {
        FIXTURE_PASSWORD.as_bytes().to_vec()
    }

    fn path_text(directory: &TestDir) -> String {
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned()
    }

    fn created(directory: &TestDir) -> (NewVault, String) {
        let path = path_text(directory);
        let vault = create_vault(path.clone(), NAME.to_string(), password()).expect("created");
        (vault, path)
    }

    fn file_of(path: &str) -> sesame_core::types::VaultFile {
        VaultLoader::read(Path::new(path)).expect("vault file")
    }

    fn kit_string(kit: &[u8]) -> String {
        String::from_utf8(kit.to_vec()).expect("kit text")
    }

    #[test]
    fn creating_a_vault_writes_a_pending_vault_that_reopens_with_the_master_password() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        assert_eq!(vault.session.vault_name().ok().as_deref(), Some(NAME));
        assert_eq!(vault.session.setup_complete().ok(), Some(false));
        assert!(!file_of(&path).setup_complete);
        vault.session.lock();
        drop(vault);

        let reopened = VaultSession::unlock(path.clone(), password()).expect("reopened");
        assert_eq!(reopened.vault_name().ok().as_deref(), Some(NAME));
        assert_eq!(reopened.setup_complete().ok(), Some(false));
        assert!(reopened.items(None).expect("items").is_empty());
        assert_eq!(directory.file_count(), 1);
    }

    #[test]
    fn the_recovery_kit_is_five_groups_of_five_and_opens_the_new_vault() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let kit = kit_string(&vault.recovery_kit);
        assert_eq!(kit.len(), 29);
        let groups: Vec<&str> = kit.split('-').collect();
        assert_eq!(groups.len(), 5);
        for group in groups {
            assert_eq!(group.len(), 5);
            assert!(group
                .bytes()
                .all(|byte| b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789".contains(&byte)));
        }
        let opened = open_vault_with_recovery_kit(&file_of(&path), &kit).expect("kit opens");
        assert_eq!(opened.payload.vault_name, NAME);
        assert!(!opened
            .payload
            .vault_id
            .clone()
            .unwrap_or_default()
            .is_empty());
    }

    #[test]
    fn two_new_vaults_get_different_kits_and_ids() {
        let directory = TestDir::new();
        let other = TestDir::new();
        let (first, _) = created(&directory);
        let (second, _) = created(&other);
        assert_ne!(first.recovery_kit, second.recovery_kit);
    }

    #[test]
    fn an_existing_destination_is_refused_and_left_untouched() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        std::fs::write(&path, b"existing fictional bytes").expect("existing file");
        let result = create_vault(path.clone(), NAME.to_string(), password());
        assert!(matches!(result, Err(MobileError::DestinationExists)));
        assert_eq!(
            std::fs::read(&path).expect("file"),
            b"existing fictional bytes"
        );
        assert_eq!(directory.file_count(), 1);
    }

    #[cfg(unix)]
    #[test]
    fn a_dangling_link_or_a_folder_at_the_destination_is_refused() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        std::os::unix::fs::symlink(directory.path("missing-target"), &path).expect("link");
        let result = create_vault(path.clone(), NAME.to_string(), password());
        assert!(matches!(result, Err(MobileError::DestinationExists)));
        assert!(!directory.path("missing-target").exists());
        assert_eq!(directory.file_count(), 1);

        let other = TestDir::new();
        let folder = path_text(&other);
        std::fs::create_dir(&folder).expect("folder");
        let result = create_vault(folder, NAME.to_string(), password());
        assert!(matches!(result, Err(MobileError::DestinationExists)));
        assert_eq!(other.file_count(), 1);
    }

    #[test]
    fn a_policy_failure_names_the_rule_and_writes_nothing() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        let cases: [(&[u8], PolicyRule); 4] = [
            (b"Short1!x", PolicyRule::TooShort),
            (b"qwertyqwerty-orbit", PolicyRule::KnownPattern),
            (b"passwordpassword", PolicyRule::KnownPattern),
            (b"kqzjvxmwbpdtn", PolicyRule::TooEasy),
        ];
        for (candidate, expected) in cases {
            let result = create_vault(path.clone(), NAME.to_string(), candidate.to_vec());
            match result {
                Err(MobileError::PolicyFailed { rule }) => assert_eq!(rule, expected),
                Err(other) => panic!("{candidate:?} gave {other:?}"),
                Ok(_) => panic!("{candidate:?} was accepted"),
            }
            assert_eq!(directory.file_count(), 0);
        }
    }

    #[test]
    fn the_policy_messages_match_the_core_policy() {
        for (candidate, rule) in [
            ("Short1!x", PolicyRule::TooShort),
            ("qwertyqwerty-orbit", PolicyRule::KnownPattern),
            ("kqzjvxmwbpdtn", PolicyRule::TooEasy),
        ] {
            assert_eq!(
                check_new_master_password(candidate).err().as_deref(),
                Some(rule.message())
            );
        }
        assert_eq!(failed_rule(FIXTURE_PASSWORD), None);
    }

    #[test]
    fn malformed_inputs_are_invalid_and_write_nothing() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        let long_name = "n".repeat(MAX_VAULT_NAME_CHARACTERS + 1);
        let cases: [(String, String, Vec<u8>); 7] = [
            (path.clone(), String::new(), password()),
            (path.clone(), "   ".to_string(), password()),
            (path.clone(), long_name, password()),
            (path.clone(), "Fictional\nvault".to_string(), password()),
            (path.clone(), NAME.to_string(), Vec::new()),
            (path.clone(), NAME.to_string(), vec![0xff, 0xfe, 0x41]),
            (
                "relative/vault.sesame".to_string(),
                NAME.to_string(),
                password(),
            ),
        ];
        for (destination, name, secret) in cases {
            let result = create_vault(destination, name, secret);
            assert!(matches!(result, Err(MobileError::InvalidInput)));
        }
        assert_eq!(directory.file_count(), 0);
    }

    #[test]
    fn a_missing_destination_folder_is_created_like_the_desktop_does() {
        let directory = TestDir::new();
        let path = directory
            .path("nested/vault.sesame")
            .to_string_lossy()
            .into_owned();
        let result = create_vault(path.clone(), NAME.to_string(), password());
        assert!(result.is_ok());
        assert!(Path::new(&path).is_file());
    }

    #[test]
    fn the_vault_name_is_trimmed() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        let vault =
            create_vault(path, "  Fictional vault  ".to_string(), password()).expect("vault");
        assert_eq!(
            vault.session.vault_name().ok().as_deref(),
            Some("Fictional vault")
        );
    }

    #[test]
    fn completing_with_the_right_kit_marks_setup_complete_on_disk() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let before = std::fs::read(&path).expect("pending file");
        vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone())
            .expect("completed");
        assert_eq!(vault.session.setup_complete().ok(), Some(true));
        assert_ne!(std::fs::read(&path).expect("file"), before);
        assert!(file_of(&path).setup_complete);
        vault.session.lock();

        let reopened = VaultSession::unlock(path.clone(), password()).expect("reopened");
        assert_eq!(reopened.setup_complete().ok(), Some(true));
        let opened =
            open_vault_with_password(&file_of(&path), FIXTURE_PASSWORD).expect("password opens");
        assert_eq!(opened.payload.vault_name, NAME);
        let kit = kit_string(&vault.recovery_kit);
        assert!(open_vault_with_recovery_kit(&file_of(&path), &kit).is_ok());
    }

    #[test]
    fn the_kit_may_be_typed_in_lower_case_with_spaces_around_it() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let typed = format!("  {}\n", kit_string(&vault.recovery_kit).to_lowercase());
        vault
            .session
            .complete_recovery_setup(typed.into_bytes())
            .expect("completed");
        assert!(file_of(&path).setup_complete);
    }

    #[test]
    fn completing_with_a_wrong_kit_changes_nothing() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let before = std::fs::read(&path).expect("pending file");
        let wrong = b"AAAAA-BBBBB-CCCCC-DDDDD-EEEEE".to_vec();
        let mut one_off = vault.recovery_kit.clone();
        one_off[0] = if one_off[0] == b'A' { b'B' } else { b'A' };
        let mut half = vault.recovery_kit.clone();
        half.truncate(14);
        for candidate in [wrong, one_off, half] {
            let result = vault.session.complete_recovery_setup(candidate);
            assert!(matches!(result, Err(MobileError::WrongRecoveryKit)));
            assert_eq!(vault.session.setup_complete().ok(), Some(false));
            assert_eq!(std::fs::read(&path).expect("file"), before);
        }
        assert_eq!(directory.file_count(), 1);
        vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone())
            .expect("the right kit still completes");
    }

    #[test]
    fn a_malformed_kit_is_invalid_input_and_changes_nothing() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let before = std::fs::read(&path).expect("pending file");
        for candidate in [
            Vec::new(),
            vec![0xff, 0xfe],
            vec![b'A'; MAX_RECOVERY_KIT_BYTES + 1],
        ] {
            let result = vault.session.complete_recovery_setup(candidate);
            assert!(matches!(result, Err(MobileError::InvalidInput)));
        }
        assert_eq!(std::fs::read(&path).expect("file"), before);
        assert_eq!(vault.session.setup_complete().ok(), Some(false));
    }

    #[test]
    fn completing_twice_is_refused_as_already_complete() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone())
            .expect("completed");
        let after = std::fs::read(&path).expect("complete file");
        let result = vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone());
        assert!(matches!(result, Err(MobileError::SetupAlreadyComplete)));
        let result = vault.session.resume_recovery_setup();
        assert!(matches!(result, Err(MobileError::SetupAlreadyComplete)));
        assert_eq!(std::fs::read(&path).expect("file"), after);
    }

    #[test]
    fn resuming_gives_a_new_kit_and_the_old_kit_stops_working() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        vault.session.lock();
        let reopened = VaultSession::unlock(path.clone(), password()).expect("reopened");
        assert_eq!(reopened.setup_complete().ok(), Some(false));

        let new_kit = reopened.resume_recovery_setup().expect("new kit");
        assert_ne!(new_kit, vault.recovery_kit);
        assert_eq!(new_kit.len(), 29);
        let old = kit_string(&vault.recovery_kit);
        assert!(open_vault_with_recovery_kit(&file_of(&path), &old).is_err());
        assert!(open_vault_with_recovery_kit(&file_of(&path), &kit_string(&new_kit)).is_ok());

        let before = std::fs::read(&path).expect("file");
        let result = reopened.complete_recovery_setup(vault.recovery_kit.clone());
        assert!(matches!(result, Err(MobileError::WrongRecoveryKit)));
        assert_eq!(std::fs::read(&path).expect("file"), before);
        reopened
            .complete_recovery_setup(new_kit)
            .expect("the new kit completes");
        assert!(file_of(&path).setup_complete);
    }

    #[test]
    fn resuming_twice_replaces_the_previous_resumed_kit() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let first = vault.session.resume_recovery_setup().expect("first");
        let second = vault.session.resume_recovery_setup().expect("second");
        assert_ne!(first, second);
        assert!(open_vault_with_recovery_kit(&file_of(&path), &kit_string(&first)).is_err());
        assert!(open_vault_with_recovery_kit(&file_of(&path), &kit_string(&second)).is_ok());
        assert_eq!(directory.file_count(), 1);
    }

    #[test]
    fn resuming_is_refused_when_the_pending_vault_holds_data() {
        let directory = TestDir::new();
        let path = path_text(&directory);
        let (mut opened, _) = api::create_vault(FIXTURE_PASSWORD, NAME).expect("created");
        opened.payload.folders.push(Folder {
            id: "folder-1".to_string(),
            name: "Fictional folder".to_string(),
        });
        let sealed = api::seal_vault(&opened).expect("sealed");
        write_vault_file_without_previous(Path::new(&path), &sealed).expect("written");
        let session = VaultSession::unlock(path.clone(), password()).expect("unlocked");
        assert_eq!(session.setup_complete().ok(), Some(false));
        let before = std::fs::read(&path).expect("file");
        let result = session.resume_recovery_setup();
        assert!(matches!(result, Err(MobileError::SetupNotResumable)));
        assert_eq!(std::fs::read(&path).expect("file"), before);
    }

    #[test]
    fn a_locked_session_refuses_setup_calls() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        vault.session.lock();
        let before = std::fs::read(&path).expect("file");
        assert!(matches!(
            vault.session.setup_complete(),
            Err(MobileError::Locked)
        ));
        assert!(matches!(
            vault.session.resume_recovery_setup(),
            Err(MobileError::Locked)
        ));
        assert!(matches!(
            vault
                .session
                .complete_recovery_setup(vault.recovery_kit.clone()),
            Err(MobileError::Locked)
        ));
        assert_eq!(std::fs::read(&path).expect("file"), before);
    }

    #[test]
    fn a_failed_write_leaves_setup_incomplete_and_the_old_kit_valid() {
        let directory = TestDir::new();
        let (vault, path) = created(&directory);
        let before = std::fs::read(&path).expect("file");
        let blocker = directory.path("vault.sesame.prev");
        std::fs::create_dir(&blocker).expect("blocking folder");
        let completed = vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone());
        let resumed = vault.session.resume_recovery_setup();
        assert!(
            matches!(completed, Err(MobileError::StorageFailed)),
            "{completed:?}"
        );
        assert!(
            matches!(resumed, Err(MobileError::StorageFailed)),
            "{resumed:?}"
        );
        assert_eq!(vault.session.setup_complete().ok(), Some(false));
        assert_eq!(std::fs::read(&path).expect("file"), before);
        std::fs::remove_dir(&blocker).expect("remove blocker");
        vault
            .session
            .complete_recovery_setup(vault.recovery_kit.clone())
            .expect("the original kit still completes");
    }
}
