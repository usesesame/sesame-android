use std::path::{Path, PathBuf};
use std::time::Instant;

use sesame_core::api::open_vault_with_recovery_kit;
use sesame_core::loader::VaultLoader;

use super::*;
use crate::fixtures::FIXTURE_PASSWORD;
use crate::health::PolicyRule;
use crate::session::SessionCore;
use crate::setup::create_vault;
use crate::test_support::TestDir;

const NEW_PASSWORD: &[u8] = b"fictional-heron-lantern-77";

type Attempt<'a> = (Option<&'a [u8]>, Option<&'a [u8]>, &'a [u8]);

struct Ready {
    core: SessionCore,
    path: PathBuf,
    kit: Vec<u8>,
}

fn ready(directory: &TestDir) -> Ready {
    let path = directory.path("vault.sesame");
    let text = path.to_string_lossy().into_owned();
    let created = create_vault(
        text.clone(),
        "Fictional phone vault".to_string(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    let kit = created.recovery_kit.clone();
    created
        .session
        .complete_recovery_setup(kit.clone())
        .expect("setup complete");
    created.session.lock();
    drop(created);
    let mut core = SessionCore::open(&text, FIXTURE_PASSWORD.as_bytes()).expect("unlocked");
    core.create_folder("Fictional folder").expect("folder");
    Ready { core, path, kit }
}

fn kit_text(kit: &[u8]) -> String {
    String::from_utf8(kit.to_vec()).expect("kit text")
}

fn opens_with_kit(path: &Path, kit: &[u8]) -> bool {
    let file = VaultLoader::read(path).expect("file");
    open_vault_with_recovery_kit(&file, &kit_text(kit)).is_ok()
}

fn change(
    ready: &mut Ready,
    current: Option<&[u8]>,
    kit: Option<&[u8]>,
    new_password: &[u8],
) -> Result<ChangedMasterPassword, MobileError> {
    ready
        .core
        .change_master_password(Instant::now(), current, kit, new_password)
}

#[test]
fn changing_with_the_kit_gives_a_new_password_key_and_kit() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = ready.core.epoch();
    let old_kit = ready.kit.clone();
    let changed = change(
        &mut ready,
        Some(FIXTURE_PASSWORD.as_bytes()),
        Some(&old_kit),
        NEW_PASSWORD,
    )
    .expect("changed");
    assert_eq!(changed.recovery_kit.len(), 29);
    assert_ne!(changed.recovery_kit, old_kit);
    assert_ne!(ready.core.epoch(), before);
    assert_eq!(ready.core.folder_list().expect("folders").len(), 1);

    let text = ready.path.to_string_lossy().into_owned();
    assert!(SessionCore::open(&text, FIXTURE_PASSWORD.as_bytes()).is_err());
    let reopened = SessionCore::open(&text, NEW_PASSWORD).expect("new password opens");
    assert_eq!(reopened.folder_list().expect("folders").len(), 1);
    assert!(opens_with_kit(&ready.path, &changed.recovery_kit));
    assert!(!opens_with_kit(&ready.path, &old_kit));
}

#[test]
fn the_kit_alone_is_enough_when_the_current_password_is_forgotten() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let kit = ready.kit.clone();
    change(&mut ready, None, Some(&kit), NEW_PASSWORD).expect("changed");
    let text = ready.path.to_string_lossy().into_owned();
    assert!(SessionCore::open(&text, NEW_PASSWORD).is_ok());
}

#[test]
fn a_change_removes_the_local_safety_copies_and_the_previous_file() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let copies = directory.path("backups");
    std::fs::create_dir_all(&copies).expect("folder");
    std::fs::write(
        copies.join("sesame-before-import-1-fictional.sesame"),
        b"old copy",
    )
    .expect("copy");
    assert!(ready.path.with_extension("sesame.prev").exists());
    let kit = ready.kit.clone();
    let changed = change(&mut ready, None, Some(&kit), NEW_PASSWORD).expect("changed");
    assert_eq!(changed.safety_copies_remaining, Some(0));
    assert_eq!(std::fs::read_dir(&copies).expect("listing").count(), 0);
    assert!(!ready.path.with_extension("sesame.prev").exists());
}

#[test]
fn an_unreadable_safety_copy_folder_reports_an_unknown_count() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    std::fs::write(directory.path("backups"), b"fictional obstruction").expect("obstruction");
    let kit = ready.kit.clone();
    let changed = change(&mut ready, None, Some(&kit), NEW_PASSWORD).expect("changed");
    assert!(changed.safety_copies_remaining.is_none());
    assert!(opens_with_kit(&ready.path, &changed.recovery_kit));
}

#[test]
fn a_change_ends_the_reveal_grant() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let now = Instant::now();
    ready
        .core
        .grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    let kit = ready.kit.clone();
    change(&mut ready, None, Some(&kit), NEW_PASSWORD).expect("changed");
    assert!(ready
        .core
        .reveal_field(now, "missing", crate::search::ItemKind::Login, "password")
        .is_err_and(|error| matches!(error, MobileError::PresenceRequired)));
}

#[test]
fn a_wrong_kit_or_password_refuses_and_changes_nothing() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = std::fs::read(&ready.path).expect("file");
    let epoch = ready.core.epoch();
    let kit = ready.kit.clone();
    assert!(matches!(
        change(
            &mut ready,
            None,
            Some(b"AAAAA-BBBBB-CCCCC-DDDDD-EEEEE"),
            NEW_PASSWORD
        ),
        Err(MobileError::WrongRecoveryKit)
    ));
    assert!(matches!(
        change(
            &mut ready,
            Some(b"fictional wrong password"),
            Some(&kit),
            NEW_PASSWORD
        ),
        Err(MobileError::PasswordIncorrect)
    ));
    assert_eq!(std::fs::read(&ready.path).expect("file"), before);
    assert_eq!(ready.core.epoch(), epoch);
    assert!(opens_with_kit(&ready.path, &kit));
}

#[test]
fn repeated_wrong_credentials_start_the_cooldown() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let now = Instant::now();
    for _ in 0..3 {
        assert!(matches!(
            ready.core.change_master_password(
                now,
                None,
                Some(b"AAAAA-BBBBB-CCCCC-DDDDD-EEEEE"),
                NEW_PASSWORD
            ),
            Err(MobileError::WrongRecoveryKit)
        ));
    }
    let kit = ready.kit.clone();
    assert!(matches!(
        ready
            .core
            .change_master_password(now, None, Some(&kit), NEW_PASSWORD),
        Err(MobileError::PresenceCooldown)
    ));
}

#[test]
fn a_setup_complete_vault_needs_the_kit() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = std::fs::read(&ready.path).expect("file");
    for kit in [None, Some(&b""[..]), Some(&b"   "[..])] {
        assert!(matches!(
            change(
                &mut ready,
                Some(FIXTURE_PASSWORD.as_bytes()),
                kit,
                NEW_PASSWORD
            ),
            Err(MobileError::RecoveryKitRequired)
        ));
    }
    assert_eq!(std::fs::read(&ready.path).expect("file"), before);
}

#[test]
fn a_new_password_that_fails_the_policy_names_the_rule_and_counts_no_failure() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = std::fs::read(&ready.path).expect("file");
    let kit = ready.kit.clone();
    for _ in 0..4 {
        match change(&mut ready, None, Some(&kit), b"Short1!x") {
            Err(MobileError::PolicyFailed { rule }) => assert_eq!(rule, PolicyRule::TooShort),
            Err(other) => panic!("{other:?}"),
            Ok(_) => panic!("accepted"),
        }
    }
    assert!(matches!(
        change(&mut ready, None, Some(&kit), b"passwordpassword"),
        Err(MobileError::PolicyFailed {
            rule: PolicyRule::KnownPattern
        })
    ));
    assert_eq!(std::fs::read(&ready.path).expect("file"), before);
    change(&mut ready, None, Some(&kit), NEW_PASSWORD).expect("still allowed");
}

#[test]
fn malformed_inputs_are_invalid_and_change_nothing() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = std::fs::read(&ready.path).expect("file");
    let kit = ready.kit.clone();
    let long_kit = vec![b'A'; 257];
    let cases: [Attempt; 4] = [
        (None, Some(&kit), b""),
        (None, Some(&kit), &[0xff, 0xfe, 0x41]),
        (None, Some(&[0xff, 0xfe]), NEW_PASSWORD),
        (None, Some(&long_kit), NEW_PASSWORD),
    ];
    for (current, kit, new_password) in cases {
        assert!(matches!(
            change(&mut ready, current, kit, new_password),
            Err(MobileError::InvalidInput)
        ));
    }
    assert!(matches!(
        change(&mut ready, Some(&[0xff, 0xfe]), Some(&kit), NEW_PASSWORD),
        Err(MobileError::InvalidInput)
    ));
    assert_eq!(std::fs::read(&ready.path).expect("file"), before);
}

#[test]
fn a_locked_session_refuses() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    ready.core.lock();
    let kit = ready.kit.clone();
    assert!(matches!(
        change(&mut ready, None, Some(&kit), NEW_PASSWORD),
        Err(MobileError::Locked)
    ));
}

#[test]
fn a_failed_write_keeps_the_old_password_and_kit() {
    let directory = TestDir::new();
    let mut ready = ready(&directory);
    let before = std::fs::read(&ready.path).expect("file");
    let blocker = ready.path.with_extension("sesame.prev");
    let _ = std::fs::remove_file(&blocker);
    std::fs::create_dir(&blocker).expect("blocking folder");
    std::fs::write(blocker.join("keep"), b"fictional").expect("blocking content");
    let kit = ready.kit.clone();
    let result = change(&mut ready, None, Some(&kit), NEW_PASSWORD);
    assert!(
        matches!(result, Err(MobileError::StorageFailed)),
        "{:?}",
        result.err()
    );
    assert_eq!(std::fs::read(&ready.path).expect("file"), before);
    assert!(opens_with_kit(&ready.path, &kit));
    let text = ready.path.to_string_lossy().into_owned();
    assert!(SessionCore::open(&text, FIXTURE_PASSWORD.as_bytes()).is_ok());
    assert_eq!(ready.core.folder_list().expect("folders").len(), 1);
}
