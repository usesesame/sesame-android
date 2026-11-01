use crate::error::{MobileError, ValidationReason};
use crate::folders::Folder;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

fn names(core: &crate::session::SessionCore) -> Vec<String> {
    core.folders()
        .expect("folders")
        .into_iter()
        .map(|folder| folder.name)
        .collect()
}

#[test]
fn folders_are_listed_by_name_with_their_ids() {
    let directory = TestDir::new();
    let core = writable_core(&directory);
    assert_eq!(
        core.folders().expect("folders"),
        vec![
            Folder {
                id: SECOND_FOLDER_ID.to_string(),
                name: "Household".to_string()
            },
            Folder {
                id: FOLDER_ID.to_string(),
                name: "Travel Desk".to_string()
            },
        ]
    );
}

#[test]
fn a_folder_is_created_trimmed_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let epoch = core.epoch();
    let folder = core.create_folder("  Garden  ").expect("created");
    assert_eq!(folder.name, "Garden");
    assert!(!folder.id.is_empty());
    assert_eq!(core.epoch(), epoch + 1);
    assert_eq!(names(&core), ["Garden", "Household", "Travel Desk"]);
    assert_eq!(
        names(&reopened(&directory)),
        ["Garden", "Household", "Travel Desk"]
    );
    assert!(reopened(&directory)
        .folders()
        .expect("folders")
        .contains(&folder));
}

#[test]
fn folder_names_are_limited_to_100_characters() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.create_folder(&text_of(100)).expect("at the limit");
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.create_folder(&text_of(101)).err(),
        Some(invalid(ValidationReason::TooLong, "name"))
    );
    assert_untouched(&core, &directory, &before);
    assert_eq!(
        core.rename_folder(FOLDER_ID, &text_of(101)).err(),
        Some(invalid(ValidationReason::TooLong, "name"))
    );
    core.rename_folder(FOLDER_ID, &"b".repeat(100))
        .expect("rename at the limit");
    assert_eq!(
        core.rename_folder(FOLDER_ID, &text_of(101)).err(),
        Some(invalid(ValidationReason::TooLong, "name"))
    );
}

#[test]
fn a_blank_folder_name_is_required() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.create_folder("   ").err(),
        Some(invalid(ValidationReason::Required, "name"))
    );
    assert_eq!(
        core.rename_folder(FOLDER_ID, "").err(),
        Some(invalid(ValidationReason::Required, "name"))
    );
    assert_untouched(&core, &directory, &before);
}

#[test]
fn a_duplicate_folder_name_is_refused_whatever_its_ascii_case() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    for name in ["Travel Desk", "travel desk", "  TRAVEL DESK  "] {
        assert_eq!(
            core.create_folder(name).err(),
            Some(invalid(ValidationReason::Duplicate, "name")),
            "{name}"
        );
        assert_eq!(
            core.rename_folder(SECOND_FOLDER_ID, name).err(),
            Some(invalid(ValidationReason::Duplicate, "name")),
            "{name}"
        );
    }
    assert_untouched(&core, &directory, &before);
    core.rename_folder(FOLDER_ID, "TRAVEL DESK")
        .expect("a folder may change the case of its own name");
    assert_eq!(names(&core), ["Household", "TRAVEL DESK"]);
}

#[test]
fn renaming_updates_the_search_index_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert!(!core
        .search("lighthouse", None, 20)
        .expect("search")
        .iter()
        .any(|item| item.id == IDENTITY_ID));
    let epoch = core.epoch();
    core.rename_folder(FOLDER_ID, " Lighthouse ")
        .expect("renamed");
    assert_eq!(core.epoch(), epoch + 1);
    assert!(core
        .search("lighthouse", None, 20)
        .expect("search")
        .iter()
        .any(|item| item.id == IDENTITY_ID));
    assert!(names(&reopened(&directory)).contains(&"Lighthouse".to_string()));
}

#[test]
fn renaming_or_deleting_an_unknown_folder_fails_without_writing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.rename_folder("missing", "Name").err(),
        Some(invalid(ValidationReason::FolderMissing, "folderId"))
    );
    assert_eq!(
        core.delete_folder("missing").err(),
        Some(invalid(ValidationReason::FolderMissing, "folderId"))
    );
    assert_untouched(&core, &directory, &before);
}

#[test]
fn deleting_a_folder_unfiles_active_trashed_and_historic_items() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.delete_item(CARD_ID, 3).expect("trashed");
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 3, "Edited once"),
    )
    .expect("edited");
    let epoch = core.epoch();
    core.delete_folder(FOLDER_ID).expect("deleted");
    assert_eq!(core.epoch(), epoch + 1);
    assert_eq!(names(&core), ["Household"]);
    let payload = payload_of(&core);
    for item in payload.item_views() {
        assert_eq!(item.metadata().item_folder_id(), None, "{}", item.id());
    }
    assert!(payload
        .trash
        .iter()
        .all(|entry| entry.item.metadata().item_folder_id().is_none()));
    assert!(payload
        .history
        .iter()
        .all(|entry| entry.item.metadata().item_folder_id().is_none()));
    assert_eq!(crate::lineage::revision(&stored(&core, WIFI_ID)), 4);
    let again = reopened(&directory);
    assert_eq!(names(&again), ["Household"]);
    assert!(payload_of(&again)
        .item_views()
        .iter()
        .all(|item| item.metadata().item_folder_id().is_none()));
}

#[test]
fn an_item_is_filed_unfiled_and_refiled() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.set_item_folder(IDENTITY_ID, Some(SECOND_FOLDER_ID))
        .expect("filed");
    assert_eq!(
        stored(&core, IDENTITY_ID).metadata().item_folder_id(),
        Some(SECOND_FOLDER_ID)
    );
    assert_eq!(crate::lineage::revision(&stored(&core, IDENTITY_ID)), 4);
    core.set_item_folder(IDENTITY_ID, None).expect("unfiled");
    assert_eq!(stored(&core, IDENTITY_ID).metadata().item_folder_id(), None);
    core.set_item_folder(IDENTITY_ID, Some("  folder-b  "))
        .expect("trimmed");
    core.set_item_folder(LOGIN_ID, Some(SECOND_FOLDER_ID))
        .expect("login filed");
    assert_eq!(
        stored_login(&core, LOGIN_ID).folder_id.as_deref(),
        Some(SECOND_FOLDER_ID)
    );
    core.set_item_folder(LOGIN_ID, Some("  "))
        .expect("blank unfiles");
    assert_eq!(stored_login(&core, LOGIN_ID).folder_id, None);
    let again = reopened(&directory);
    assert_eq!(
        stored(&again, IDENTITY_ID).metadata().item_folder_id(),
        Some(SECOND_FOLDER_ID)
    );
    assert_eq!(history_len(&core, IDENTITY_ID), 0);
}

#[test]
fn filing_into_a_missing_folder_or_a_missing_item_fails_without_writing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.set_item_folder(IDENTITY_ID, Some("missing")).err(),
        Some(invalid(ValidationReason::FolderMissing, "folderId"))
    );
    assert_eq!(
        core.set_item_folder("missing", Some(FOLDER_ID)).err(),
        Some(MobileError::ItemNotFound)
    );
    assert_untouched(&core, &directory, &before);
}
