use sesame_core::secret_fields::secret_value;
use sesame_core::types::TaggedItem;

use crate::error::ValidationReason;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

type Slots = &'static [(&'static str, &'static str)];

const SLOTTED: &[(ItemKind, &str, Slots)] = &[
    (
        ItemKind::Card,
        CARD_ID,
        &[("number", OLD_CARD_NUMBER), ("securityCode", OLD_CARD_CODE)],
    ),
    (
        ItemKind::WifiNetwork,
        WIFI_ID,
        &[("password", OLD_WIFI_PASSWORD)],
    ),
    (
        ItemKind::SshKey,
        SSH_ID,
        &[
            ("privateKey", OLD_PRIVATE_KEY),
            ("passphrase", OLD_PASSPHRASE),
        ],
    ),
    (
        ItemKind::SoftwareLicense,
        LICENSE_ID,
        &[("licenseKey", OLD_LICENSE_KEY)],
    ),
    (
        ItemKind::Document,
        DOCUMENT_ID,
        &[("documentNumber", OLD_DOCUMENT_NUMBER)],
    ),
    (
        ItemKind::SecureNote,
        LOCKED_NOTE_ID,
        &[("content", OLD_NOTE_BODY)],
    ),
    (
        ItemKind::CustomRecord,
        CUSTOM_ID,
        &[
            ("field:1", OLD_CUSTOM_SECRET_ONE),
            ("field:2", OLD_CUSTOM_SECRET_TWO),
        ],
    ),
];

#[derive(Clone, Copy, Debug)]
enum Mode {
    Absent,
    Empty,
    Supplied,
    Unlisted,
}

fn base_edit(kind: ItemKind, id: &str) -> ItemDraft {
    let draft = ItemDraft::edit(kind, id, 3, "Edited title");
    if kind != ItemKind::CustomRecord {
        return draft;
    }
    draft
        .with_field("field:0:label", "Row")
        .with_field("field:0:value", "B4")
        .with_field("field:1:label", "Spare code")
        .with_field("field:1:kind", "secret")
        .with_field("field:2:label", "Main code")
        .with_field("field:2:kind", "secret")
}

fn draft_for(kind: ItemKind, id: &str, slots: Slots, target: usize, mode: Mode) -> ItemDraft {
    let mut draft = base_edit(kind, id);
    for (position, (key, _)) in slots.iter().enumerate() {
        if position != target {
            draft = draft.keeping(key);
            continue;
        }
        draft = match mode {
            Mode::Absent => draft.keeping(key),
            Mode::Empty => draft.keeping_empty(key),
            Mode::Supplied => draft.with_secret(key, " fresh "),
            Mode::Unlisted => draft,
        };
    }
    draft
}

#[test]
fn each_secret_slot_keeps_replaces_or_clears_independently() {
    for (kind, id, slots) in SLOTTED {
        for target in 0..slots.len() {
            for mode in [Mode::Absent, Mode::Empty, Mode::Supplied, Mode::Unlisted] {
                let directory = TestDir::new();
                let mut core = writable_core(&directory);
                save(&mut core, draft_for(*kind, id, slots, target, mode))
                    .unwrap_or_else(|error| panic!("{kind:?} {mode:?}: {error:?}"));
                let after = stored(&core, id);
                for (position, (key, old)) in slots.iter().enumerate() {
                    let value = secret_value(&after, key)
                        .unwrap_or_else(|| panic!("{kind:?} lost the slot {key}"));
                    let expected = if position != target {
                        old.to_string()
                    } else {
                        match mode {
                            Mode::Absent | Mode::Empty => old.to_string(),
                            Mode::Supplied => "fresh".to_string(),
                            Mode::Unlisted => String::new(),
                        }
                    };
                    assert_eq!(*value, expected, "{kind:?} {key} {mode:?}");
                }
                if !matches!(mode, Mode::Unlisted) {
                    continue;
                }
                let again = stored(&reopened(&directory), id);
                for (key, _) in slots.iter() {
                    assert_eq!(
                        secret_value(&again, key).map(|value| (*value).clone()),
                        secret_value(&after, key).map(|value| (*value).clone()),
                        "{kind:?} {key} after reopening"
                    );
                }
            }
        }
    }
}

#[test]
fn a_whitespace_only_secret_counts_as_empty_and_keeps_when_listed() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        base_edit(ItemKind::WifiNetwork, WIFI_ID).with_secret("password", "   "),
    )
    .expect("saved");
    let TaggedItem::WifiNetwork(ref network) = stored(&core, WIFI_ID) else {
        panic!("not a network");
    };
    assert_eq!(network.password, OLD_WIFI_PASSWORD);
}

#[test]
fn a_secret_that_is_not_utf8_is_refused_and_nothing_is_written() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id, slots) in SLOTTED {
        let (key, _) = slots[0];
        let draft = base_edit(*kind, id).with_secret_bytes(key, vec![0xff, 0xfe, 0x41]);
        assert_rejected(
            &mut core,
            &directory,
            draft,
            invalid(ValidationReason::Invalid, key),
        );
    }
}

#[test]
fn a_secret_slot_the_kind_does_not_have_is_refused() {
    let cases = [
        (ItemKind::Identity, "password"),
        (ItemKind::Card, "password"),
        (ItemKind::WifiNetwork, "number"),
        (ItemKind::SshKey, "licenseKey"),
        (ItemKind::SoftwareLicense, "documentNumber"),
        (ItemKind::Document, "content"),
        (ItemKind::CustomRecord, "notes"),
        (ItemKind::Login, "number"),
    ];
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, key) in cases {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe").with_secret(key, "value"),
            invalid(ValidationReason::Unknown, "secrets"),
        );
    }
}

#[test]
fn a_repeated_secret_slot_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::WifiNetwork, "Probe")
            .with_secret("password", "one")
            .keeping("password"),
        invalid(ValidationReason::Duplicate, "secrets"),
    );
}

#[test]
fn legacy_slots_are_accepted_untouched_and_refused_when_given_a_value() {
    let kept = [
        (ItemKind::Login, LOGIN_ID),
        (ItemKind::Identity, IDENTITY_ID),
        (ItemKind::SecureNote, NOTE_ID),
        (ItemKind::Card, CARD_ID),
    ];
    for (kind, id) in kept {
        let directory = TestDir::new();
        let mut core = writable_core(&directory);
        save(
            &mut core,
            ItemDraft::edit(kind, id, 3, "Edited").keeping("legacy:0"),
        )
        .unwrap_or_else(|error| panic!("{kind:?}: {error:?}"));
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::edit(kind, id, 4, "Edited").with_secret("legacy:0", "overwrite"),
            invalid(ValidationReason::Unknown, "secrets"),
        );
    }
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::edit(ItemKind::WifiNetwork, WIFI_ID, 3, "Edited").keeping("legacy:0"),
        invalid(ValidationReason::Unknown, "secrets"),
    );
}

#[test]
fn a_note_body_goes_in_a_secret_slot_only_while_the_note_is_locked() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::SecureNote, "Open").with_secret("content", "body"),
        invalid(ValidationReason::Unknown, "secrets"),
    );
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::SecureNote, "Locked")
            .with_field("locked", "true")
            .with_field("content", "body"),
        invalid(ValidationReason::Unknown, "content"),
    );
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::edit(ItemKind::SecureNote, LOCKED_NOTE_ID, 3, "Still locked")
            .with_field("content", "body"),
        invalid(ValidationReason::Unknown, "content"),
    );
}

#[test]
fn locking_an_open_note_carries_the_supplied_body_into_the_secret_slot() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::SecureNote, NOTE_ID, 3, "Now locked")
            .with_field("locked", "true")
            .with_secret("content", "moved body"),
    )
    .expect("locked");
    let TaggedItem::SecureNote(ref note) = stored(&core, NOTE_ID) else {
        panic!("not a note");
    };
    assert!(note.locked);
    assert_eq!(note.content, "moved body");
}

#[test]
fn custom_secret_fields_follow_their_old_position_when_reordered() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::CustomRecord, CUSTOM_ID, 3, "Reordered")
            .with_field("field:0:label", "Main code")
            .with_field("field:0:kind", "secret")
            .with_field("field:1:label", "Row")
            .with_field("field:1:value", "B4")
            .with_field("field:2:label", "Spare code")
            .with_field("field:2:kind", "secret")
            .keeping("field:0<-2")
            .keeping("field:2<-1"),
    )
    .expect("reordered");
    let TaggedItem::CustomRecord(ref record) = stored(&core, CUSTOM_ID) else {
        panic!("not a record");
    };
    assert_eq!(record.fields[0].label, "Main code");
    assert_eq!(record.fields[0].value, OLD_CUSTOM_SECRET_TWO);
    assert_eq!(record.fields[1].value, "B4");
    assert_eq!(record.fields[2].value, OLD_CUSTOM_SECRET_ONE);
}

#[test]
fn custom_record_secret_keys_must_name_a_secret_field() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let base = || {
        ItemDraft::new(ItemKind::CustomRecord, "Probe")
            .with_field("field:0:label", "Plain")
            .with_field("field:1:label", "Hidden")
            .with_field("field:1:kind", "secret")
    };
    for key in [
        "field:0",
        "field:2",
        "field:x",
        "field:1<-x",
        "field:",
        "other",
    ] {
        assert_rejected(
            &mut core,
            &directory,
            base().with_secret(key, "value"),
            invalid(ValidationReason::Unknown, "secrets"),
        );
    }
    assert_rejected(
        &mut core,
        &directory,
        base().with_secret("field:1", "a").keeping("field:1<-1"),
        invalid(ValidationReason::Duplicate, "secrets"),
    );
}

#[test]
fn a_custom_secret_value_cannot_travel_as_a_plain_field() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::CustomRecord, "Probe")
            .with_field("field:0:label", "Hidden")
            .with_field("field:0:kind", "secret")
            .with_field("field:0:value", "leaks"),
        invalid(ValidationReason::Unknown, "field:0:value"),
    );
}

#[test]
fn no_error_repeats_a_secret_value() {
    let needle = "needle-secret-value-9931";
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let drafts = vec![
        ItemDraft::new(ItemKind::Card, "").with_secret("number", needle),
        ItemDraft::new(ItemKind::Card, "Probe")
            .with_secret("number", &text_of(40))
            .with_secret("securityCode", needle),
        ItemDraft::new(ItemKind::Card, "Probe")
            .with_secret("number", needle)
            .with_secret("bogus", needle),
        ItemDraft::new(ItemKind::Card, "Probe")
            .with_secret("number", needle)
            .with_field("bogus", needle),
        ItemDraft::new(ItemKind::Login, "Probe")
            .with_secret("password", needle)
            .with_totp(needle),
        ItemDraft::new(ItemKind::Login, "Probe")
            .with_secret("password", needle)
            .with_field("url", "https://"),
        ItemDraft::edit(ItemKind::Login, LOGIN_ID, 99, "Probe").with_secret("password", needle),
        ItemDraft::new(ItemKind::Identity, "Probe").with_secret("password", needle),
        ItemDraft::new(ItemKind::Login, "Probe")
            .with_secret("password", needle)
            .with_id(LOGIN_ID),
    ];
    for draft in drafts {
        let error = save(&mut core, draft).expect_err("refused");
        let text = format!("{error:?} {error} {error:#?}");
        assert!(!text.contains(needle), "{text}");
    }
}
