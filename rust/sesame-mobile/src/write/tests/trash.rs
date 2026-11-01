use sesame_core::types::{Identity, TaggedItem, TrashedItem};

use crate::error::MobileError;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

const EVERY_ITEM: [(ItemKind, &str); 9] = [
    (ItemKind::Login, LOGIN_ID),
    (ItemKind::Identity, IDENTITY_ID),
    (ItemKind::SecureNote, NOTE_ID),
    (ItemKind::Card, CARD_ID),
    (ItemKind::WifiNetwork, WIFI_ID),
    (ItemKind::SshKey, SSH_ID),
    (ItemKind::SoftwareLicense, LICENSE_ID),
    (ItemKind::Document, DOCUMENT_ID),
    (ItemKind::CustomRecord, CUSTOM_ID),
];

fn trashed_identity(id: &str, title: &str, deleted_at: u64) -> TrashedItem {
    let mut identity = Identity::default();
    identity.id = id.to_string();
    identity.label = title.to_string();
    identity.revision = 2;
    TrashedItem {
        item: TaggedItem::Identity(identity),
        deleted_at,
    }
}

#[test]
fn deleting_moves_every_kind_to_trash_and_out_of_lists_and_search() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in EVERY_ITEM {
        let title = stored(&core, id).metadata().item_title().to_string();
        let epoch = core.epoch();
        core.delete_item(id, 3).expect("deleted");
        assert_eq!(core.epoch(), epoch + 1);
        assert!(!core
            .items(None)
            .expect("items")
            .iter()
            .any(|item| item.id == id));
        assert!(core
            .search(&title, None, 10)
            .expect("search")
            .iter()
            .all(|item| item.id != id));
        let trash = core.trash().expect("trash");
        let entry = trash
            .iter()
            .find(|entry| entry.item.id == id)
            .unwrap_or_else(|| panic!("{kind:?} is not in trash"));
        assert_eq!(entry.item.kind, kind);
        assert_eq!(entry.item.title, title);
        assert!(entry.deleted_at >= old_timestamp_in_days(0) - 5);
        assert_eq!(history_len(&core, id), 0);
    }
    assert_eq!(core.trash().expect("trash").len(), EVERY_ITEM.len());
    let again = reopened(&directory);
    let left: Vec<String> = again
        .items(None)
        .expect("items")
        .into_iter()
        .map(|item| item.id)
        .collect();
    assert_eq!(left, [LOCKED_NOTE_ID]);
    assert_eq!(again.trash().expect("trash").len(), EVERY_ITEM.len());
}

#[test]
fn restoring_returns_the_item_with_its_values_secrets_and_revision() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before: Vec<String> = EVERY_ITEM
        .iter()
        .map(|(_, id)| fingerprint(&stored(&core, id)))
        .collect();
    for (_, id) in EVERY_ITEM {
        core.delete_item(id, 3).expect("deleted");
    }
    for (position, (kind, id)) in EVERY_ITEM.into_iter().enumerate() {
        let epoch = core.epoch();
        let summary = core.restore_item(id).expect("restored");
        assert_eq!(summary.id, id);
        assert_eq!(summary.kind, kind);
        assert_eq!(core.epoch(), epoch + 1);
        assert_eq!(
            fingerprint(&stored(&core, id)),
            before[position],
            "{kind:?}"
        );
    }
    assert!(core.trash().expect("trash").is_empty());
    let again = reopened(&directory);
    for (position, (_, id)) in EVERY_ITEM.into_iter().enumerate() {
        assert_eq!(fingerprint(&stored(&again, id)), before[position]);
    }
    assert!(again.trash().expect("trash").is_empty());
}

#[test]
fn the_trash_lists_only_items_deleted_within_30_days_newest_first() {
    let directory = TestDir::new();
    let mut core = writable_core_with(&directory, |payload| {
        payload.trash = vec![
            trashed_identity("gone-old", "Thirty one days", old_timestamp_in_days(31)),
            trashed_identity("recent", "One day", old_timestamp_in_days(1)),
            trashed_identity("edge", "Twenty nine days", old_timestamp_in_days(29)),
            trashed_identity("long-gone", "Ninety days", old_timestamp_in_days(90)),
        ];
    });
    let listed: Vec<String> = core
        .trash()
        .expect("trash")
        .into_iter()
        .map(|entry| entry.item.id)
        .collect();
    assert_eq!(listed, ["recent", "edge"]);
    assert_eq!(
        core.restore_item("gone-old").err(),
        Some(MobileError::ItemNotFound)
    );
    core.restore_item("edge").expect("inside the window");

    core.set_favourite(IDENTITY_ID, false).expect("any commit");
    let remaining: Vec<String> = payload_of(&core)
        .trash
        .iter()
        .map(|entry| entry.item.id().to_string())
        .collect();
    assert_eq!(remaining, ["recent"], "the commit pruned expired entries");
}

#[test]
fn a_deleted_item_is_pruned_with_the_core_rules_when_it_is_deleted_again_later() {
    let directory = TestDir::new();
    let mut core = writable_core_with(&directory, |payload| {
        payload.trash = vec![trashed_identity("old", "Old", old_timestamp_in_days(40))];
    });
    assert!(core.trash().expect("trash").is_empty());
    core.delete_item(IDENTITY_ID, 3).expect("deleted");
    let ids: Vec<String> = payload_of(&core)
        .trash
        .iter()
        .map(|entry| entry.item.id().to_string())
        .collect();
    assert_eq!(ids, [IDENTITY_ID]);
}

#[test]
fn restore_refuses_a_taken_id_and_writes_nothing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.delete_item(IDENTITY_ID, 3).expect("deleted");
    let replacement = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Newer item").with_id(IDENTITY_ID),
    )
    .expect("the id is free while the old item is in trash");
    assert_eq!(replacement.id, IDENTITY_ID);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.restore_item(IDENTITY_ID).err(),
        Some(MobileError::IdTaken)
    );
    assert_untouched(&core, &directory, &before);
    assert_eq!(core.trash().expect("trash").len(), 1);
}

#[test]
fn deleting_or_restoring_an_unknown_item_fails_without_writing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.delete_item("missing", 1).err(),
        Some(MobileError::ItemNotFound)
    );
    assert_eq!(
        core.restore_item("missing").err(),
        Some(MobileError::ItemNotFound)
    );
    assert_eq!(
        core.restore_item("  ").err(),
        Some(MobileError::ItemNotFound)
    );
    assert_untouched(&core, &directory, &before);
}

#[test]
fn an_item_cannot_be_restored_twice() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.delete_item(CARD_ID, 3).expect("deleted");
    core.restore_item(CARD_ID).expect("restored");
    assert_eq!(
        core.restore_item(CARD_ID).err(),
        Some(MobileError::ItemNotFound)
    );
}
