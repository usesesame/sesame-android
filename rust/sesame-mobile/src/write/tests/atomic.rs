use std::time::Instant;

use crate::error::MobileError;
use crate::search::ItemKind;
use crate::session::SessionCore;
use crate::test_support::{digest, target, TestDir};
use crate::write_support::*;

type Operation = (
    &'static str,
    fn(&mut SessionCore) -> Result<(), MobileError>,
);

fn operations() -> Vec<Operation> {
    vec![
        ("create", |core| {
            save(core, ItemDraft::new(ItemKind::Identity, "Created")).map(|_| ())
        }),
        ("edit a login", |core| {
            save(
                core,
                ItemDraft::edit(ItemKind::Login, LOGIN_ID, 3, "Edited login")
                    .with_secret("password", "replacement-secret"),
            )
            .map(|_| ())
        }),
        ("edit a record", |core| {
            save(
                core,
                ItemDraft::edit(ItemKind::Card, CARD_ID, 3, "Edited card").keeping("number"),
            )
            .map(|_| ())
        }),
        ("delete", |core| core.delete_item(WIFI_ID, 3)),
        ("restore", |core| core.restore_item(SSH_ID).map(|_| ())),
        ("favourite", |core| core.set_favourite(IDENTITY_ID, false)),
        ("add a tag", |core| core.add_tag(IDENTITY_ID, "fresh")),
        ("remove a tag", |core| {
            core.remove_tag(IDENTITY_ID, "old-tag")
        }),
        ("create a folder", |core| {
            core.create_folder("Brand new").map(|_| ())
        }),
        ("rename a folder", |core| {
            core.rename_folder(FOLDER_ID, "Renamed desk")
        }),
        ("delete a folder", |core| {
            core.delete_folder(SECOND_FOLDER_ID)
        }),
        ("file an item", |core| {
            core.set_item_folder(IDENTITY_ID, None)
        }),
        ("restore a version", |core| {
            let version = core
                .history(LICENSE_ID)?
                .first()
                .map(|entry| entry.version.clone())
                .ok_or(MobileError::ItemNotFound)?;
            core.restore_version(LICENSE_ID, &version).map(|_| ())
        }),
    ]
}

fn prepared_core(directory: &TestDir) -> SessionCore {
    let mut core = writable_core(directory);
    core.delete_item(SSH_ID, 3).expect("setup delete");
    save(
        &mut core,
        ItemDraft::edit(ItemKind::SoftwareLicense, LICENSE_ID, 3, "Edited once")
            .keeping("licenseKey"),
    )
    .expect("setup edit");
    core
}

fn block_the_previous_copy(directory: &TestDir) {
    let previous = directory.path("vault.sesame.prev");
    let _ = std::fs::remove_file(&previous);
    std::fs::create_dir(&previous).expect("blocking directory");
}

fn unblock_the_previous_copy(directory: &TestDir) {
    std::fs::remove_dir(directory.path("vault.sesame.prev")).expect("unblock");
}

#[test]
fn a_failed_commit_leaves_the_file_the_memory_the_index_and_the_tickets_as_they_were() {
    for (name, operation) in operations() {
        let directory = TestDir::new();
        let mut core = prepared_core(&directory);
        let tickets = target("test.example.app", &[digest('a')]);
        let ticket = core
            .begin_release(Instant::now(), LOGIN_ID, &tickets)
            .expect("ticket");
        block_the_previous_copy(&directory);
        let before = snapshot(&core, &directory);
        let state = state_of(&core);
        let search = core.search("harbor", None, 10).expect("search");
        let folders = core.folders();

        let result = operation(&mut core);

        assert_eq!(result.err(), Some(MobileError::StorageFailed), "{name}");
        assert_untouched(&core, &directory, &before);
        assert_eq!(
            state_of(&core),
            state,
            "{name}: the in-memory vault changed"
        );
        assert_eq!(core.search("harbor", None, 10).expect("search"), search);
        assert_eq!(core.folders(), folders);
        assert_eq!(
            std::fs::read_dir(directory.root())
                .expect("listing")
                .filter_map(Result::ok)
                .filter(|entry| entry.file_name().to_string_lossy().ends_with(".tmp"))
                .count(),
            0,
            "{name}: a temporary file was left behind"
        );
        core.redeem(Instant::now(), &ticket, &tickets)
            .unwrap_or_else(|error| panic!("{name}: the ticket was lost: {error:?}"));

        let reread = reopened(&directory);
        assert_eq!(
            state_of(&reread),
            state,
            "{name}: the file differs from memory"
        );

        unblock_the_previous_copy(&directory);
        let epoch = core.epoch();
        operation(&mut core).unwrap_or_else(|error| panic!("{name} after recovery: {error:?}"));
        assert_eq!(core.epoch(), epoch + 1, "{name}");
        assert_ne!(vault_bytes(&directory), before.bytes, "{name}");
        assert_ne!(state_of(&core), state, "{name}");
        assert_eq!(state_of(&reopened(&directory)), state_of(&core), "{name}");
    }
}

#[test]
fn a_write_that_replaces_the_vault_file_with_a_directory_fails_cleanly() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let state = state_of(&core);
    std::fs::remove_file(directory.path("vault.sesame")).expect("remove");
    std::fs::create_dir(directory.path("vault.sesame")).expect("directory in its place");
    let result = save(&mut core, ItemDraft::new(ItemKind::Identity, "Lost"));
    assert_eq!(result.err(), Some(MobileError::StorageFailed));
    assert_eq!(state_of(&core), state);
    assert_eq!(core.items(None).expect("items").len(), 10);
}

#[test]
fn every_successful_write_is_readable_from_disk_with_the_master_password() {
    let directory = TestDir::new();
    let mut core = prepared_core(&directory);
    for (name, operation) in operations() {
        if name == "restore" {
            continue;
        }
        operation(&mut core).unwrap_or_else(|error| panic!("{name}: {error:?}"));
        assert_eq!(state_of(&reopened(&directory)), state_of(&core), "{name}");
    }
    core.restore_item(SSH_ID).expect("restore");
    assert_eq!(state_of(&reopened(&directory)), state_of(&core));
}

fn another_vault() -> Vec<u8> {
    let other = TestDir::new();
    let mut core = writable_core(&other);
    core.create_folder("Made elsewhere").expect("other change");
    vault_bytes(&other)
}

#[test]
fn a_vault_changed_outside_sesame_is_not_overwritten() {
    let other = another_vault();
    for (name, operation) in operations() {
        let directory = TestDir::new();
        let mut core = prepared_core(&directory);
        std::fs::write(directory.path("vault.sesame"), &other).expect("changed vault");
        let before = snapshot(&core, &directory);

        let result = operation(&mut core);

        assert_eq!(
            result.err(),
            Some(MobileError::VaultChangedOnDisk),
            "{name}"
        );
        assert_untouched(&core, &directory, &before);
    }
}
