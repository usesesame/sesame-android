use crate::error::{MobileError, ValidationReason};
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

fn favourite_of(core: &crate::session::SessionCore, id: &str) -> bool {
    core.items(None)
        .expect("items")
        .into_iter()
        .find(|item| item.id == id)
        .map(|item| item.favourite)
        .expect("listed item")
}

#[test]
fn favourites_toggle_for_every_kind_and_survive_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in EVERY_ITEM {
        let epoch = core.epoch();
        core.set_favourite(id, false).expect("cleared");
        assert!(!favourite_of(&core, id), "{kind:?}");
        assert_eq!(core.epoch(), epoch + 1);
        assert_eq!(crate::lineage::revision(&stored(&core, id)), 4);
        assert_eq!(history_len(&core, id), 0);
    }
    let cleared = reopened(&directory);
    let remaining = cleared.home().expect("home").favourites;
    assert_eq!(remaining.len(), 1);
    assert_eq!(remaining[0].id, LOCKED_NOTE_ID);
    for (_, id) in EVERY_ITEM {
        core.set_favourite(id, true).expect("set");
        assert!(favourite_of(&core, id));
    }
    let set = reopened(&directory);
    assert_eq!(
        set.home().expect("home").favourites.len(),
        EVERY_ITEM.len() + 1
    );
}

#[test]
fn a_favourite_change_on_an_unknown_item_fails_without_writing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.set_favourite("missing", true).err(),
        Some(MobileError::ItemNotFound)
    );
    assert_untouched(&core, &directory, &before);
}

#[test]
fn a_tag_is_added_trimmed_and_found_by_search_after_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in EVERY_ITEM {
        core.add_tag(id, "  quokka  ").expect("added");
        assert_eq!(
            stored(&core, id).metadata().item_tags(),
            ["old-tag".to_string(), "quokka".to_string()],
            "{kind:?}"
        );
    }
    let found = core.search("quokka", None, 50).expect("search");
    assert_eq!(found.len(), EVERY_ITEM.len());
    let again = reopened(&directory);
    assert_eq!(
        again.search("quokka", None, 50).expect("search").len(),
        EVERY_ITEM.len()
    );
}

#[test]
fn adding_a_tag_that_exists_in_another_case_adds_nothing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.add_tag(IDENTITY_ID, "OLD-TAG").expect("accepted");
    assert_eq!(
        stored(&core, IDENTITY_ID).metadata().item_tags(),
        ["old-tag".to_string()]
    );
}

#[test]
fn a_tag_must_be_present_and_at_most_50_characters() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.add_tag(IDENTITY_ID, &text_of(50))
        .expect("at the limit");
    let before = snapshot(&core, &directory);
    assert_eq!(
        core.add_tag(IDENTITY_ID, &text_of(51)).err(),
        Some(invalid(ValidationReason::TooLong, "tag"))
    );
    assert_eq!(
        core.add_tag(IDENTITY_ID, "   ").err(),
        Some(invalid(ValidationReason::Required, "tag"))
    );
    assert_eq!(
        core.add_tag("missing", "tag").err(),
        Some(MobileError::ItemNotFound)
    );
    assert_untouched(&core, &directory, &before);
}

#[test]
fn the_tag_limit_of_adding_differs_from_the_record_form_limit() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Long tag").with_tags(&[&text_of(64)]),
    )
    .expect("a form tag may be 64 characters");
    assert_eq!(
        core.add_tag(&summary.id, &text_of(64)).err(),
        Some(invalid(ValidationReason::TooLong, "tag"))
    );
}

#[test]
fn a_tag_is_removed_whatever_its_case_and_a_missing_tag_changes_nothing() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.add_tag(CARD_ID, "second").expect("added");
    core.remove_tag(CARD_ID, " OLD-tag ").expect("removed");
    assert_eq!(
        stored(&core, CARD_ID).metadata().item_tags(),
        ["second".to_string()]
    );
    assert!(!reopened(&directory)
        .search("old-tag", None, 10)
        .expect("search")
        .iter()
        .any(|item| item.id == CARD_ID));
    let before = snapshot(&core, &directory);
    core.remove_tag(CARD_ID, "never-there")
        .expect("nothing to remove");
    assert_untouched(&core, &directory, &before);
    assert_eq!(
        core.remove_tag(CARD_ID, "  ").err(),
        Some(invalid(ValidationReason::Required, "tag"))
    );
    assert_eq!(
        core.remove_tag("missing", "tag").err(),
        Some(MobileError::ItemNotFound)
    );
    assert_untouched(&core, &directory, &before);
}
