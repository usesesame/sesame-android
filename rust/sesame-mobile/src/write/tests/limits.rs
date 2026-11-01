use crate::error::ValidationReason;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

#[derive(Clone, Copy)]
enum Place {
    Field,
    Secret,
}

const RECORD_LIMITS: &[(ItemKind, Place, &str, usize)] = &[
    (ItemKind::Identity, Place::Field, "fullName", 256),
    (ItemKind::Identity, Place::Field, "email", 320),
    (ItemKind::Identity, Place::Field, "phone", 64),
    (ItemKind::Identity, Place::Field, "addressLine1", 256),
    (ItemKind::Identity, Place::Field, "addressLine2", 256),
    (ItemKind::Identity, Place::Field, "city", 128),
    (ItemKind::Identity, Place::Field, "region", 128),
    (ItemKind::Identity, Place::Field, "postalCode", 32),
    (ItemKind::Identity, Place::Field, "country", 128),
    (ItemKind::Card, Place::Field, "cardholderName", 256),
    (ItemKind::Card, Place::Field, "expiryMonth", 8),
    (ItemKind::Card, Place::Field, "expiryYear", 8),
    (ItemKind::Card, Place::Field, "brand", 64),
    (ItemKind::Card, Place::Field, "notes", 4_000),
    (ItemKind::Card, Place::Secret, "number", 32),
    (ItemKind::Card, Place::Secret, "securityCode", 8),
    (ItemKind::WifiNetwork, Place::Field, "ssid", 64),
    (ItemKind::WifiNetwork, Place::Field, "securityType", 32),
    (ItemKind::WifiNetwork, Place::Field, "notes", 4_000),
    (ItemKind::WifiNetwork, Place::Secret, "password", 256),
    (ItemKind::SshKey, Place::Field, "keyType", 32),
    (ItemKind::SshKey, Place::Field, "publicKey", 4_000),
    (ItemKind::SshKey, Place::Field, "notes", 4_000),
    (ItemKind::SshKey, Place::Secret, "privateKey", 16_000),
    (ItemKind::SshKey, Place::Secret, "passphrase", 256),
    (ItemKind::SoftwareLicense, Place::Field, "productName", 256),
    (
        ItemKind::SoftwareLicense,
        Place::Field,
        "purchasedFrom",
        256,
    ),
    (ItemKind::SoftwareLicense, Place::Field, "purchaseDate", 32),
    (ItemKind::SoftwareLicense, Place::Field, "notes", 4_000),
    (ItemKind::SoftwareLicense, Place::Secret, "licenseKey", 512),
    (ItemKind::Document, Place::Field, "documentType", 64),
    (ItemKind::Document, Place::Field, "issuingAuthority", 256),
    (ItemKind::Document, Place::Field, "issueDate", 32),
    (ItemKind::Document, Place::Field, "expiryDate", 32),
    (ItemKind::Document, Place::Field, "notes", 4_000),
    (ItemKind::Document, Place::Secret, "documentNumber", 128),
    (ItemKind::SecureNote, Place::Field, "content", 20_000),
    (ItemKind::CustomRecord, Place::Field, "notes", 4_000),
];

fn draft_with(kind: ItemKind, place: Place, key: &str, length: usize) -> ItemDraft {
    let value = text_of(length);
    match place {
        Place::Field => ItemDraft::new(kind, "Limit probe").with_field(key, &value),
        Place::Secret => ItemDraft::new(kind, "Limit probe").with_secret(key, &value),
    }
}

#[test]
fn every_record_limit_accepts_the_maximum_and_refuses_one_more() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, place, key, max) in RECORD_LIMITS {
        save(&mut core, draft_with(*kind, *place, key, *max))
            .unwrap_or_else(|error| panic!("{kind:?} {key} at {max}: {error:?}"));
        assert_rejected(
            &mut core,
            &directory,
            draft_with(*kind, *place, key, max + 1),
            invalid(ValidationReason::TooLong, key),
        );
    }
}

#[test]
fn the_locked_note_body_has_the_same_limit_as_an_open_one() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let locked = |length: usize| {
        ItemDraft::new(ItemKind::SecureNote, "Locked probe")
            .with_field("locked", "true")
            .with_secret("content", &text_of(length))
    };
    save(&mut core, locked(20_000)).expect("at the limit");
    assert_rejected(
        &mut core,
        &directory,
        locked(20_001),
        invalid(ValidationReason::TooLong, "content"),
    );
}

#[test]
fn custom_record_labels_values_and_field_counts_have_limits() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let with_field = |label: &str, value: &str| {
        ItemDraft::new(ItemKind::CustomRecord, "Record")
            .with_field("field:0:label", label)
            .with_field("field:0:value", value)
    };
    save(&mut core, with_field(&text_of(160), &text_of(4_000))).expect("at the limits");
    assert_rejected(
        &mut core,
        &directory,
        with_field(&text_of(161), "x"),
        invalid(ValidationReason::TooLong, "field:0:label"),
    );
    assert_rejected(
        &mut core,
        &directory,
        with_field("label", &text_of(4_001)),
        invalid(ValidationReason::TooLong, "field:0:value"),
    );
    assert_rejected(
        &mut core,
        &directory,
        with_field("   ", "x"),
        invalid(ValidationReason::Required, "field:0:label"),
    );

    let many = |count: usize| {
        let mut draft = ItemDraft::new(ItemKind::CustomRecord, "Many");
        for index in 0..count {
            draft = draft.with_field(&format!("field:{index}:label"), "Label");
        }
        draft
    };
    save(&mut core, many(50)).expect("fifty fields");
    assert_rejected(
        &mut core,
        &directory,
        many(51),
        invalid(ValidationReason::TooMany, "fields"),
    );
}

#[test]
fn a_custom_secret_value_has_the_field_value_limit() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let secret = |length: usize| {
        ItemDraft::new(ItemKind::CustomRecord, "Secret record")
            .with_field("field:0:label", "Code")
            .with_field("field:0:kind", "secret")
            .with_secret("field:0", &text_of(length))
    };
    save(&mut core, secret(4_000)).expect("at the limit");
    assert_rejected(
        &mut core,
        &directory,
        secret(4_001),
        invalid(ValidationReason::TooLong, "field:0"),
    );
}

#[test]
fn titles_are_required_and_limited_to_160_characters_for_every_kind() {
    let kinds = [
        ItemKind::Login,
        ItemKind::Identity,
        ItemKind::SecureNote,
        ItemKind::Card,
        ItemKind::WifiNetwork,
        ItemKind::SshKey,
        ItemKind::SoftwareLicense,
        ItemKind::Document,
        ItemKind::CustomRecord,
    ];
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in kinds {
        save(&mut core, ItemDraft::new(kind, &text_of(160)))
            .unwrap_or_else(|error| panic!("{kind:?} at 160: {error:?}"));
        save(
            &mut core,
            ItemDraft::new(kind, &format!("  {}  ", text_of(160))),
        )
        .unwrap_or_else(|error| panic!("{kind:?} padded: {error:?}"));
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, &text_of(161)),
            invalid(ValidationReason::TooLong, "title"),
        );
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, ""),
            invalid(ValidationReason::Required, "title"),
        );
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, " \t "),
            invalid(ValidationReason::Required, "title"),
        );
    }
}

#[test]
fn the_title_limit_counts_characters_not_bytes() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let wide: String = "é".repeat(160);
    save(&mut core, ItemDraft::new(ItemKind::Identity, &wide)).expect("160 two byte characters");
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::Identity, &"é".repeat(161)),
        invalid(ValidationReason::TooLong, "title"),
    );
}

#[test]
fn record_tags_are_limited_to_64_characters_and_blank_tags_are_dropped() {
    let kinds = [
        ItemKind::Identity,
        ItemKind::SecureNote,
        ItemKind::Card,
        ItemKind::WifiNetwork,
        ItemKind::SshKey,
        ItemKind::SoftwareLicense,
        ItemKind::Document,
        ItemKind::CustomRecord,
    ];
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in kinds {
        let tag_at_limit = text_of(64);
        let summary = save(
            &mut core,
            ItemDraft::new(kind, "Tagged").with_tags(&[&tag_at_limit, "  ", "kept", "kept"]),
        )
        .unwrap_or_else(|error| panic!("{kind:?}: {error:?}"));
        assert_eq!(
            stored(&core, &summary.id).metadata().item_tags(),
            [tag_at_limit.clone(), "kept".to_string(), "kept".to_string()],
            "{kind:?}"
        );
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Tagged").with_tags(&[&text_of(65)]),
            invalid(ValidationReason::TooLong, "tags"),
        );
    }
}

#[test]
fn a_creation_folder_must_exist_and_is_kept_on_the_new_item() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::Identity, "Filed").with_folder("missing-folder"),
        invalid(ValidationReason::FolderMissing, "folderId"),
    );
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Filed").with_folder(SECOND_FOLDER_ID),
    )
    .expect("saved");
    assert_eq!(
        stored(&core, &summary.id).metadata().item_folder_id(),
        Some(SECOND_FOLDER_ID)
    );
}

#[test]
fn an_item_id_longer_than_128_characters_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Long id").with_id(&text_of(128)),
    )
    .expect("128 characters");
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::Identity, "Long id").with_id(&text_of(129)),
        invalid(ValidationReason::TooLong, "id"),
    );
}
