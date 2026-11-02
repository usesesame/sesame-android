use super::*;
use crate::fixtures::{build_vault, FIXTURE_PASSWORD};
use crate::import::import_vault;
use crate::test_support::{all_kinds_bytes, fixture_bytes, TestDir};

const OLDER_PASSWORD: &str = "fictional master password 01";
const OTHER_PASSWORD: &str = "fictional-heron-lantern-77";

fn password() -> Vec<u8> {
    FIXTURE_PASSWORD.as_bytes().to_vec()
}

fn install(directory: &TestDir, source: &[u8], secret: &str) -> (SessionCore, PathBuf) {
    let path = directory.path("vault.sesame");
    let text = path.to_string_lossy().into_owned();
    import_vault(source.to_vec(), secret.as_bytes().to_vec(), text.clone()).expect("installed");
    let core = SessionCore::open(&text, secret.as_bytes()).expect("unlocked");
    (core, path)
}

fn installed(directory: &TestDir) -> (SessionCore, PathBuf) {
    install(directory, fixture_bytes(), FIXTURE_PASSWORD)
}

fn first_item(core: &SessionCore) -> String {
    core.items(None).expect("items")[0].id.clone()
}

fn change_on_phone(core: &mut SessionCore) {
    let id = first_item(core);
    core.set_favourite(&id, true).expect("favourite");
}

fn staging_files(path: &Path) -> usize {
    std::fs::read_dir(path.parent().expect("folder").join(STAGING_DIR))
        .map(|entries| entries.count())
        .unwrap_or(0)
}

fn safety_folder(path: &Path) -> PathBuf {
    path.parent().expect("folder").join(BACKUP_DIR)
}

fn other_password_vault() -> Vec<u8> {
    let directory = TestDir::new();
    let path = directory.path("other.sesame");
    let (mut opened, kit) =
        sesame_core::api::create_vault(OTHER_PASSWORD, "Fictional other vault").expect("created");
    opened.payload.vault_name = "Fictional other vault".to_string();
    let mut session = sesame_core::UnlockedVault::from_opened(path.clone(), &opened).expect("open");
    drop(opened);
    sesame_core::storage::complete_recovery_setup_for_session(&mut session, &kit)
        .expect("setup complete");
    std::fs::read(path).expect("bytes")
}

fn older_vault() -> Vec<u8> {
    std::fs::read(
        Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/compatibility/v0.2.2.sesame"),
    )
    .expect("older fixture")
}

#[test]
fn importing_a_vault_records_a_baseline_and_nothing_counts_as_changed() {
    let directory = TestDir::new();
    let (core, path) = installed(&directory);
    let status = core.backup_status().expect("status");
    assert!(status.baseline_known);
    assert!(!status.changed_on_phone);
    assert_eq!(status.item_count, 3);
    assert!(status.baseline_set_at.is_some());
    let baseline = read_baseline(&path).expect("baseline");
    assert_eq!(baseline.revision, status.revision);
}

#[test]
fn a_write_on_the_phone_counts_as_changed() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    change_on_phone(&mut core);
    let status = core.backup_status().expect("status");
    assert!(status.changed_on_phone);
    assert!(status.baseline_known);
}

#[test]
fn a_missing_or_malformed_baseline_counts_as_changed() {
    let directory = TestDir::new();
    let (core, path) = installed(&directory);
    let baseline = baseline_path(&path).expect("baseline path");
    for content in [
        "".to_string(),
        "id-only\n".to_string(),
        "fictional-id\nnot-a-number\n1\n".to_string(),
        "fictional-id\n1\n1\nextra\n".to_string(),
        "x".repeat(MAX_BASELINE_BYTES as usize + 1),
    ] {
        std::fs::write(&baseline, content).expect("baseline");
        let status = core.backup_status().expect("status");
        assert!(status.changed_on_phone);
        assert!(!status.baseline_known);
    }
    std::fs::remove_file(&baseline).expect("removed");
    assert!(core.backup_status().expect("status").changed_on_phone);
}

#[cfg(unix)]
#[test]
fn a_linked_baseline_is_ignored() {
    let directory = TestDir::new();
    let (core, path) = installed(&directory);
    let baseline = baseline_path(&path).expect("baseline path");
    let elsewhere = directory.path("elsewhere");
    std::fs::rename(&baseline, &elsewhere).expect("moved");
    std::os::unix::fs::symlink(&elsewhere, &baseline).expect("link");
    assert!(!core.backup_status().expect("status").baseline_known);
}

#[test]
fn an_older_desktop_backup_is_upgraded_and_installed() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(&older_vault(), OLDER_PASSWORD.as_bytes())
        .expect("inspected");
    core.replace_from_backup(&inspection.token, inspection.case)
        .expect("replaced");
    let reopened =
        SessionCore::open(&path.to_string_lossy(), OLDER_PASSWORD.as_bytes()).expect("reopened");
    assert_eq!(
        reopened.backup_status().expect("status").revision,
        inspection.backup_revision
    );
}

#[test]
fn creating_a_vault_records_a_baseline() {
    let directory = TestDir::new();
    let path = directory.path("vault.sesame");
    let created = crate::setup::create_vault(
        path.to_string_lossy().into_owned(),
        "Fictional phone vault".to_string(),
        password(),
    )
    .expect("created");
    assert!(read_baseline(&path).is_some());
    assert!(
        !created
            .session
            .backup_status()
            .expect("status")
            .changed_on_phone
    );
}

#[test]
fn export_returns_the_stored_encrypted_file_exactly() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    assert_eq!(core.export_backup().expect("export"), fixture_bytes());
    change_on_phone(&mut core);
    assert_eq!(
        core.export_backup().expect("export"),
        std::fs::read(&path).expect("file")
    );
    core.lock();
    assert!(matches!(core.export_backup(), Err(MobileError::Locked)));
}

#[test]
fn the_same_backup_on_an_unchanged_phone_is_the_same_vault_case() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::SameVault);
    assert!(inspection.same_vault);
    assert!(!inspection.changed_on_phone);
    assert!(!inspection.backup_is_older);
    assert_eq!(inspection.vault_name, crate::fixtures::FIXTURE_VAULT_NAME);
    assert_eq!(inspection.item_count, 3);
    assert_eq!(inspection.login_count, 3);
    assert_eq!(inspection.backup_revision, inspection.phone_revision);
    assert!(inspection.setup_complete);
    assert!(!inspection.token.is_empty());
    assert_eq!(staging_files(&path), 0);
    assert_eq!(std::fs::read(&path).expect("file"), fixture_bytes());
}

#[test]
fn a_backup_of_this_vault_after_phone_changes_is_a_possible_fork() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    change_on_phone(&mut core);
    let inspection = core
        .inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::SameVaultChangedOnPhone);
    assert!(inspection.changed_on_phone);
    assert!(inspection.backup_is_older);
}

#[test]
fn another_vault_is_the_different_vault_case() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::DifferentVault);
    assert!(!inspection.same_vault);
    assert!(!inspection.backup_is_older);
    assert_eq!(inspection.item_count, 10);
}

#[test]
fn a_backup_with_its_own_master_password_is_inspected_with_that_password() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    let other = other_password_vault();
    assert!(matches!(
        core.inspect_backup(&other, &password()),
        Err(MobileError::BackupWrongSecret)
    ));
    let inspection = core
        .inspect_backup(&other, OTHER_PASSWORD.as_bytes())
        .expect("inspected");
    assert_eq!(inspection.vault_name, "Fictional other vault");
    assert_eq!(inspection.case, ReplaceCase::DifferentVault);
}

#[test]
fn a_wrong_password_refuses_and_leaves_nothing_behind() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let result = core.inspect_backup(fixture_bytes(), b"fictional wrong password");
    assert!(matches!(result, Err(MobileError::BackupWrongSecret)));
    assert!(core.pending_restore.is_none());
    assert_eq!(staging_files(&path), 0);
    assert_eq!(std::fs::read(&path).expect("file"), fixture_bytes());
}

#[test]
fn malformed_backups_are_unreadable_and_change_nothing() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let bytes = fixture_bytes();
    let mut tampered = bytes.to_vec();
    let middle = tampered.len() / 2;
    tampered[middle] = if tampered[middle] == b'A' { b'B' } else { b'A' };
    let cases: Vec<Vec<u8>> = vec![
        Vec::new(),
        b"not a vault".to_vec(),
        bytes[..bytes.len() / 2].to_vec(),
        vec![b'{'; MAX_VAULT_FILE_BYTES as usize + 1],
    ];
    for candidate in cases {
        assert!(matches!(
            core.inspect_backup(&candidate, &password()),
            Err(MobileError::BackupUnreadable)
        ));
    }
    let result = core.inspect_backup(&tampered, &password());
    assert!(
        matches!(
            result,
            Err(MobileError::BackupUnreadable) | Err(MobileError::BackupWrongSecret)
        ),
        "{result:?}"
    );
    assert!(matches!(
        core.inspect_backup(bytes, b""),
        Err(MobileError::InvalidInput)
    ));
    assert!(core.pending_restore.is_none());
    assert_eq!(staging_files(&path), 0);
    assert_eq!(std::fs::read(&path).expect("file"), bytes);
}

#[test]
fn a_failed_inspection_drops_an_earlier_pending_replacement() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    let first = core
        .inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    assert!(core.inspect_backup(b"not a vault", &password()).is_err());
    assert!(matches!(
        core.replace_from_backup(&first.token, first.case),
        Err(MobileError::BackupStale)
    ));
}

#[test]
fn replacing_keeps_a_safety_copy_installs_the_backup_and_locks() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    change_on_phone(&mut core);
    let before = std::fs::read(&path).expect("before");
    assert!(previous_path(&path).exists());
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    let outcome = core
        .replace_from_backup(&inspection.token, ReplaceCase::DifferentVault)
        .expect("replaced");
    assert!(core.is_locked());
    assert!(!previous_path(&path).exists());
    let safety = safety_folder(&path).join(&outcome.safety_copy);
    assert_eq!(std::fs::read(&safety).expect("safety copy"), before);
    assert!(parse_safety_name(&outcome.safety_copy).is_some());

    let reopened =
        SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("reopened");
    assert_eq!(reopened.items(None).expect("items").len(), 10);
    let status = reopened.backup_status().expect("status");
    assert!(!status.changed_on_phone);
    assert_eq!(status.revision, inspection.backup_revision);
    assert_eq!(staging_files(&path), 0);
}

#[test]
fn a_replaced_vault_opens_with_the_backups_password() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(&other_password_vault(), OTHER_PASSWORD.as_bytes())
        .expect("inspected");
    core.replace_from_backup(&inspection.token, ReplaceCase::DifferentVault)
        .expect("replaced");
    let text = path.to_string_lossy();
    assert!(SessionCore::open(&text, FIXTURE_PASSWORD.as_bytes()).is_err());
    assert!(SessionCore::open(&text, OTHER_PASSWORD.as_bytes()).is_ok());
}

#[test]
fn a_wrong_or_replayed_token_refuses_and_writes_nothing() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    assert!(matches!(
        core.replace_from_backup("fictional-other-token", inspection.case),
        Err(MobileError::BackupStale)
    ));
    assert!(matches!(
        core.replace_from_backup(&inspection.token, inspection.case),
        Err(MobileError::BackupStale)
    ));
    assert!(!core.is_locked());
    assert_eq!(std::fs::read(&path).expect("file"), fixture_bytes());
    assert!(!safety_folder(&path).exists());

    let again = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    core.replace_from_backup(&again.token, again.case)
        .expect("replaced");
    assert!(matches!(
        core.replace_from_backup(&again.token, again.case),
        Err(MobileError::Locked)
    ));
}

#[test]
fn a_confirmation_for_another_case_refuses_and_drops_the_pending_replacement() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    for wrong in [ReplaceCase::SameVault, ReplaceCase::SameVaultChangedOnPhone] {
        let again = core
            .inspect_backup(all_kinds_bytes(), &password())
            .expect("inspected");
        assert!(matches!(
            core.replace_from_backup(&again.token, wrong),
            Err(MobileError::BackupCaseMismatch)
        ));
        assert!(core.pending_restore.is_none());
    }
    assert!(matches!(
        core.replace_from_backup(&inspection.token, inspection.case),
        Err(MobileError::BackupStale)
    ));
    assert_eq!(std::fs::read(&path).expect("file"), fixture_bytes());
}

#[test]
fn a_phone_change_after_inspecting_makes_the_token_stale() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::SameVault);
    change_on_phone(&mut core);
    let changed = std::fs::read(&path).expect("changed");
    assert!(matches!(
        core.replace_from_backup(&inspection.token, ReplaceCase::SameVault),
        Err(MobileError::BackupStale)
    ));
    assert_eq!(std::fs::read(&path).expect("file"), changed);
}

#[test]
fn locking_and_cancelling_drop_the_pending_replacement() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    core.inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    core.cancel_replace();
    assert!(core.pending_restore.is_none());
    core.inspect_backup(fixture_bytes(), &password())
        .expect("inspected");
    core.lock();
    assert!(core.pending_restore.is_none());
    assert!(matches!(
        core.inspect_backup(fixture_bytes(), &password()),
        Err(MobileError::Locked)
    ));
}

#[test]
fn a_failed_safety_copy_leaves_the_vault_and_session_as_they_were() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    std::fs::write(safety_folder(&path), b"blocking file").expect("blocker");
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    assert!(matches!(
        core.replace_from_backup(&inspection.token, inspection.case),
        Err(MobileError::StorageFailed)
    ));
    assert!(!core.is_locked());
    assert_eq!(std::fs::read(&path).expect("file"), fixture_bytes());
    assert_eq!(core.items(None).expect("items").len(), 3);
    assert!(!core.backup_status().expect("status").changed_on_phone);
}

#[test]
fn safety_copies_are_listed_restored_and_deleted() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    let inspection = core
        .inspect_backup(all_kinds_bytes(), &password())
        .expect("inspected");
    let outcome = core
        .replace_from_backup(&inspection.token, inspection.case)
        .expect("replaced");
    let mut core =
        SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("reopened");
    let copies = core.safety_copies().expect("copies");
    assert_eq!(copies.len(), 1);
    assert_eq!(copies[0].name, outcome.safety_copy);
    assert_eq!(copies[0].reason, "restore");
    assert_eq!(copies[0].size_bytes, fixture_bytes().len() as u64);

    let restore = core
        .inspect_safety_copy(&outcome.safety_copy, &password())
        .expect("inspected copy");
    assert_eq!(restore.case, ReplaceCase::DifferentVault);
    let second = core
        .replace_from_backup(&restore.token, restore.case)
        .expect("restored");
    let mut core =
        SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("reopened");
    assert_eq!(core.items(None).expect("items").len(), 3);
    assert_eq!(core.safety_copies().expect("copies").len(), 2);

    core.delete_safety_copy(&outcome.safety_copy)
        .expect("deleted");
    let left = core.safety_copies().expect("copies");
    assert_eq!(left.len(), 1);
    assert_eq!(left[0].name, second.safety_copy);
    assert!(matches!(
        core.delete_safety_copy(&outcome.safety_copy),
        Err(MobileError::SafetyCopyNotFound)
    ));
}

#[test]
fn safety_copy_names_outside_the_pattern_are_refused() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    std::fs::create_dir_all(safety_folder(&path)).expect("folder");
    std::fs::write(safety_folder(&path).join("notes.txt"), b"fictional").expect("other file");
    for name in [
        "",
        "../vault.sesame",
        "vault.sesame",
        "sesame-before-restore-1-abc.sesame/../../vault.sesame",
        "sesame-before-Restore-1-abc.sesame",
        "sesame-before-restore-x-abc.sesame",
        "sesame-before-restore-1-a/b.sesame",
        "sesame-before-restore-1-.sesame",
        "notes.txt",
    ] {
        assert!(
            matches!(
                core.delete_safety_copy(name),
                Err(MobileError::InvalidInput)
            ),
            "{name}"
        );
        assert!(matches!(
            core.inspect_safety_copy(name, &password()),
            Err(MobileError::InvalidInput)
        ));
    }
    assert!(matches!(
        core.delete_safety_copy("sesame-before-restore-1-missing.sesame"),
        Err(MobileError::SafetyCopyNotFound)
    ));
    assert!(core.safety_copies().expect("copies").is_empty());
    assert!(path.exists());
}

#[cfg(unix)]
#[test]
fn a_linked_safety_copy_is_not_listed_read_or_deleted() {
    let directory = TestDir::new();
    let (mut core, path) = installed(&directory);
    std::fs::create_dir_all(safety_folder(&path)).expect("folder");
    let name = "sesame-before-restore-1-fictional.sesame";
    std::os::unix::fs::symlink(&path, safety_folder(&path).join(name)).expect("link");
    assert!(core.safety_copies().expect("copies").is_empty());
    assert!(matches!(
        core.delete_safety_copy(name),
        Err(MobileError::SafetyCopyNotFound)
    ));
    assert!(matches!(
        core.inspect_safety_copy(name, &password()),
        Err(MobileError::SafetyCopyNotFound)
    ));
    assert!(path.exists());
}

#[test]
fn a_newer_safety_copy_is_listed_first() {
    let directory = TestDir::new();
    let (core, path) = installed(&directory);
    let folder = safety_folder(&path);
    std::fs::create_dir_all(&folder).expect("folder");
    for name in [
        "sesame-before-import-100-aaaa.sesame",
        "sesame-before-restore-300-bbbb.sesame",
        "sesame-before-merge-200-cc_c-d.sesame",
    ] {
        std::fs::write(folder.join(name), b"fictional").expect("copy");
    }
    let listed: Vec<u64> = core
        .safety_copies()
        .expect("copies")
        .iter()
        .map(|copy| copy.created_at)
        .collect();
    assert_eq!(listed, vec![300, 200, 100]);
}

#[test]
fn a_backup_of_an_unfinished_vault_reports_setup_incomplete() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    let pending = TestDir::new();
    let path = pending.path("pending.sesame");
    let created = crate::setup::create_vault(
        path.to_string_lossy().into_owned(),
        "Fictional pending vault".to_string(),
        password(),
    )
    .expect("created");
    created.session.lock();
    let bytes = std::fs::read(&path).expect("bytes");
    let inspection = core.inspect_backup(&bytes, &password()).expect("inspected");
    assert!(!inspection.setup_complete);
    assert_eq!(inspection.item_count, 0);
}

#[test]
fn building_a_vault_with_the_fixture_password_differs_from_the_phone_vault() {
    let directory = TestDir::new();
    let (mut core, _) = installed(&directory);
    let other = TestDir::new();
    let path = other.path("other.sesame");
    build_vault(&path, |_| {}).expect("built");
    let inspection = core
        .inspect_backup(&std::fs::read(&path).expect("bytes"), &password())
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::DifferentVault);
}
