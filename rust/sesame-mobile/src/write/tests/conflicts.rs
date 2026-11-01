use crate::error::MobileError;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

#[test]
fn a_stale_revision_is_refused_for_every_kind_and_writes_nothing() {
    let cases = [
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
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in cases {
        for stale in [1, 2, 4, 99] {
            assert_rejected(
                &mut core,
                &directory,
                ItemDraft::edit(kind, id, stale, "Stale edit"),
                MobileError::RevisionConflict,
            );
            assert_eq!(history_len(&core, id), 0);
        }
    }
}

#[test]
fn a_second_save_with_the_old_revision_conflicts() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 3, "First"),
    )
    .expect("first");
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 3, "Replayed"),
        MobileError::RevisionConflict,
    );
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 4, "Second"),
    )
    .expect("second");
}

#[test]
fn a_favourite_change_makes_an_open_editor_stale() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.set_favourite(IDENTITY_ID, false).expect("changed");
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 3, "Stale"),
        MobileError::RevisionConflict,
    );
}

#[test]
fn an_existing_id_without_a_revision_is_a_taken_id() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in [
        (ItemKind::Identity, IDENTITY_ID),
        (ItemKind::Login, LOGIN_ID),
        (ItemKind::Card, LOGIN_ID),
    ] {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Clash").with_id(id),
            MobileError::IdTaken,
        );
    }
}

#[test]
fn a_revision_for_an_unknown_id_is_a_missing_item() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in [ItemKind::Login, ItemKind::Identity] {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::edit(kind, "no-such-item", 1, "Ghost"),
            MobileError::ItemNotFound,
        );
    }
}

#[test]
fn a_revision_without_an_id_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let mut draft = ItemDraft::new(ItemKind::Identity, "No id");
    draft.expected_revision = Some(1);
    assert_rejected(&mut core, &directory, draft, MobileError::ItemNotFound);
}

#[test]
fn saving_a_different_kind_over_an_existing_id_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::edit(ItemKind::Card, IDENTITY_ID, 3, "Wrong kind"),
        crate::error::MobileError::Validation {
            reason: crate::error::ValidationReason::KindMismatch,
            key: "kind".to_string(),
        },
    );
}

#[test]
fn deleting_with_a_stale_revision_conflicts_and_changes_nothing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.delete_item(IDENTITY_ID, 2).err(),
        Some(MobileError::RevisionConflict)
    );
    assert_untouched(&core, &directory, &before);
    assert!(core.trash().expect("trash").is_empty());
}
