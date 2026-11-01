use sesame_core::types::TaggedItem;

use crate::lineage;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

fn assert_durable(core: &crate::session::SessionCore, directory: &TestDir, id: &str) {
    let again = reopened(directory);
    assert_eq!(
        fingerprint(&stored(core, id)),
        fingerprint(&stored(&again, id))
    );
    assert_eq!(
        core.items(None).expect("items"),
        again.items(None).expect("items")
    );
}

fn assert_lineage_kept(after: &TaggedItem) {
    let metadata = after.metadata();
    assert_eq!(lineage::created_at(after), OLD_CREATED);
    assert_eq!(lineage::revision(after), 4);
    assert!(metadata.item_favourite());
    assert_eq!(metadata.item_folder_id(), Some(FOLDER_ID));
    assert_eq!(metadata.item_last_used_at(), Some(OLD_USED));
    assert_eq!(metadata.item_updated_at(), NOW);
    assert_eq!(metadata.item_tags(), ["fresh-tag".to_string()]);
}

fn assert_fresh(item: &TaggedItem, tags: &[&str]) {
    let metadata = item.metadata();
    assert_eq!(lineage::revision(item), 1);
    assert_eq!(lineage::created_at(item), NOW);
    assert_eq!(metadata.item_updated_at(), NOW);
    assert!(!metadata.item_favourite());
    assert_eq!(metadata.item_last_used_at(), None);
    assert_eq!(metadata.item_tags(), tags);
}

#[test]
fn an_identity_is_created_trimmed_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let epoch = core.epoch();
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "  Work Profile ")
            .with_tags(&[" a ", "", "b"])
            .with_folder(FOLDER_ID)
            .with_field("fullName", " Ada Example ")
            .with_field("email", "ada@example.test")
            .with_field("phone", "+370 600 00000")
            .with_field("addressLine1", "1 Fictional Way")
            .with_field("addressLine2", "Flat 2")
            .with_field("city", "Kaunas")
            .with_field("region", "Kaunas County")
            .with_field("postalCode", "44001")
            .with_field("country", "Lithuania"),
    )
    .expect("saved");
    assert_eq!(summary.kind, ItemKind::Identity);
    assert_eq!(summary.title, "Work Profile");
    assert_eq!(summary.subtitle, "Ada Example");
    assert_eq!(core.epoch(), epoch + 1);
    let TaggedItem::Identity(ref identity) = stored(&core, &summary.id) else {
        panic!("not an identity");
    };
    assert_eq!(identity.label, "Work Profile");
    assert_eq!(identity.full_name, "Ada Example");
    assert_eq!(identity.email, "ada@example.test");
    assert_eq!(identity.phone, "+370 600 00000");
    assert_eq!(identity.address_line1, "1 Fictional Way");
    assert_eq!(identity.address_line2, "Flat 2");
    assert_eq!(identity.city, "Kaunas");
    assert_eq!(identity.region, "Kaunas County");
    assert_eq!(identity.postal_code, "44001");
    assert_eq!(identity.country, "Lithuania");
    assert_eq!(identity.folder_id.as_deref(), Some(FOLDER_ID));
    assert_fresh(&stored(&core, &summary.id), &["a", "b"]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_secure_note_is_created_open_or_locked() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let open = save(
        &mut core,
        ItemDraft::new(ItemKind::SecureNote, "Open note").with_field("content", "  plain body "),
    )
    .expect("open note");
    let locked = save(
        &mut core,
        ItemDraft::new(ItemKind::SecureNote, "Locked note")
            .with_field("locked", "true")
            .with_secret("content", "hidden body"),
    )
    .expect("locked note");
    let TaggedItem::SecureNote(ref open_note) = stored(&core, &open.id) else {
        panic!("not a note");
    };
    assert_eq!(open_note.content, "plain body");
    assert!(!open_note.locked);
    let TaggedItem::SecureNote(ref locked_note) = stored(&core, &locked.id) else {
        panic!("not a note");
    };
    assert_eq!(locked_note.content, "hidden body");
    assert!(locked_note.locked);
    assert_fresh(&stored(&core, &open.id), &[]);
    assert_durable(&core, &directory, &open.id);
    assert_durable(&core, &directory, &locked.id);
}

#[test]
fn a_card_is_created_with_its_secrets_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::Card, "Spend Card")
            .with_field("cardholderName", "Ada Example")
            .with_field("expiryMonth", "04")
            .with_field("expiryYear", "2031")
            .with_field("brand", "Fictional Visa")
            .with_field("notes", "limit 500")
            .with_secret("number", " 4242424242424242 ")
            .with_secret("securityCode", "999"),
    )
    .expect("saved");
    assert_eq!(summary.subtitle, "Fictional Visa");
    let TaggedItem::Card(ref card) = stored(&core, &summary.id) else {
        panic!("not a card");
    };
    assert_eq!(card.number, "4242424242424242");
    assert_eq!(card.security_code, "999");
    assert_eq!(card.cardholder_name, "Ada Example");
    assert_eq!(card.expiry_month, "04");
    assert_eq!(card.expiry_year, "2031");
    assert_eq!(card.notes, "limit 500");
    assert!(card.legacy_fields.is_empty());
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_wifi_network_is_created_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::WifiNetwork, "Cabin")
            .with_field("ssid", "CabinNet")
            .with_field("securityType", "WPA3")
            .with_field("notes", "upstairs")
            .with_secret("password", "cabin-password"),
    )
    .expect("saved");
    assert_eq!(summary.subtitle, "CabinNet");
    let TaggedItem::WifiNetwork(ref network) = stored(&core, &summary.id) else {
        panic!("not a network");
    };
    assert_eq!(network.password, "cabin-password");
    assert_eq!(network.security_type, "WPA3");
    assert_eq!(network.notes, "upstairs");
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn an_ssh_key_is_created_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::SshKey, "Deploy key")
            .with_field("keyType", "ed25519")
            .with_field("publicKey", "ssh-ed25519 AAAA fictional")
            .with_field("notes", "ci")
            .with_secret("privateKey", "-----BEGIN FICTIONAL KEY-----")
            .with_secret("passphrase", "fictional-phrase"),
    )
    .expect("saved");
    assert_eq!(summary.subtitle, "ed25519");
    let TaggedItem::SshKey(ref key) = stored(&core, &summary.id) else {
        panic!("not a key");
    };
    assert_eq!(key.private_key, "-----BEGIN FICTIONAL KEY-----");
    assert_eq!(key.passphrase, "fictional-phrase");
    assert_eq!(key.public_key, "ssh-ed25519 AAAA fictional");
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_software_licence_is_created_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::SoftwareLicense, "Photo editor")
            .with_field("productName", "Pixel Studio")
            .with_field("purchasedFrom", "Brightmarket")
            .with_field("purchaseDate", "2026-01-02")
            .with_field("notes", "two seats")
            .with_secret("licenseKey", "AAAA-BBBB-CCCC"),
    )
    .expect("saved");
    assert_eq!(summary.subtitle, "Pixel Studio");
    let TaggedItem::SoftwareLicense(ref license) = stored(&core, &summary.id) else {
        panic!("not a licence");
    };
    assert_eq!(license.license_key, "AAAA-BBBB-CCCC");
    assert_eq!(license.purchased_from, "Brightmarket");
    assert_eq!(license.purchase_date, "2026-01-02");
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_document_is_created_without_attachments_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::Document, "Passport")
            .with_field("documentType", "Passport")
            .with_field("issuingAuthority", "Fictional Office")
            .with_field("issueDate", "2020-01-01")
            .with_field("expiryDate", "2030-01-01")
            .with_field("notes", "renew early")
            .with_secret("documentNumber", "P1234567"),
    )
    .expect("saved");
    assert_eq!(summary.subtitle, "Passport");
    let TaggedItem::Document(ref document) = stored(&core, &summary.id) else {
        panic!("not a document");
    };
    assert_eq!(document.document_number, "P1234567");
    assert_eq!(document.issuing_authority, "Fictional Office");
    assert!(document.attachments.is_empty());
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_custom_record_is_created_with_text_date_and_secret_fields() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::new(ItemKind::CustomRecord, "Gym locker")
            .with_field("notes", "second floor")
            .with_field("field:0:label", " Row ")
            .with_field("field:0:kind", "text")
            .with_field("field:0:value", " B4 ")
            .with_field("field:1:label", "Combination")
            .with_field("field:1:kind", "secret")
            .with_field("field:2:label", "Renewal")
            .with_field("field:2:kind", "date")
            .with_field("field:2:value", "2027-05-01")
            .with_field("field:3:label", "Odd")
            .with_field("field:3:kind", "something-else")
            .with_field("field:3:value", "x")
            .with_secret("field:1", " 12-34-56 "),
    )
    .expect("saved");
    let TaggedItem::CustomRecord(ref record) = stored(&core, &summary.id) else {
        panic!("not a record");
    };
    assert_eq!(record.notes, "second floor");
    assert_eq!(record.fields.len(), 4);
    assert_eq!(record.fields[0].label, "Row");
    assert_eq!(record.fields[0].value, "B4");
    assert_eq!(record.fields[0].kind, "text");
    assert_eq!(record.fields[1].kind, "secret");
    assert_eq!(record.fields[1].value, "12-34-56");
    assert_eq!(record.fields[2].kind, "date");
    assert_eq!(record.fields[3].kind, "text");
    assert_fresh(&stored(&core, &summary.id), &[]);
    assert_durable(&core, &directory, &summary.id);
}

#[test]
fn a_chosen_id_is_used_and_a_blank_one_is_generated() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let chosen = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Chosen").with_id("  chosen-id  "),
    )
    .expect("chosen");
    assert_eq!(chosen.id, "chosen-id");
    let generated = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Generated").with_id("   "),
    )
    .expect("generated");
    assert!(!generated.id.trim().is_empty());
    assert_ne!(generated.id, "chosen-id");
}

#[test]
fn an_identity_edit_keeps_its_lineage_and_legacy_fields_and_records_history() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        ItemDraft::edit(ItemKind::Identity, IDENTITY_ID, 3, "Renamed profile")
            .with_tags(&["fresh-tag"])
            .with_field("fullName", "Marlow Changed"),
    )
    .expect("edited");
    assert_eq!(summary.title, "Renamed profile");
    assert_eq!(summary.subtitle, "Marlow Changed");
    let after = stored(&core, IDENTITY_ID);
    assert_lineage_kept(&after);
    let TaggedItem::Identity(ref identity) = after else {
        panic!("not an identity");
    };
    assert_eq!(identity.legacy_fields.len(), 1);
    assert_eq!(identity.legacy_fields[0].value, "legacy-secret");
    assert_eq!(history_len(&core, IDENTITY_ID), 1);
    assert_durable(&core, &directory, IDENTITY_ID);
}

#[test]
fn a_secure_note_edit_keeps_its_lineage_and_a_locked_note_stays_locked() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::SecureNote, NOTE_ID, 3, "Renamed note")
            .with_tags(&["fresh-tag"])
            .with_field("content", "new open body"),
    )
    .expect("open note edited");
    let TaggedItem::SecureNote(ref note) = stored(&core, NOTE_ID) else {
        panic!("not a note");
    };
    assert_eq!(note.content, "new open body");
    assert_eq!(note.legacy_fields.len(), 1);
    assert_lineage_kept(&stored(&core, NOTE_ID));

    save(
        &mut core,
        ItemDraft::edit(ItemKind::SecureNote, LOCKED_NOTE_ID, 3, "Renamed locked")
            .with_tags(&["fresh-tag"])
            .with_field("locked", "false")
            .keeping("content"),
    )
    .expect("locked note edited");
    let TaggedItem::SecureNote(ref locked) = stored(&core, LOCKED_NOTE_ID) else {
        panic!("not a note");
    };
    assert!(locked.locked, "an edit cannot unlock a note");
    assert_eq!(locked.content, OLD_NOTE_BODY);
    assert_lineage_kept(&stored(&core, LOCKED_NOTE_ID));
    assert_durable(&core, &directory, LOCKED_NOTE_ID);
}

#[test]
fn a_card_edit_keeps_its_lineage_and_legacy_fields() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Card, CARD_ID, 3, "Renamed card")
            .with_tags(&["fresh-tag"])
            .with_field("brand", "Fictional Mastercard")
            .keeping("number")
            .keeping("securityCode"),
    )
    .expect("edited");
    let after = stored(&core, CARD_ID);
    assert_lineage_kept(&after);
    let TaggedItem::Card(ref card) = after else {
        panic!("not a card");
    };
    assert_eq!(card.brand, "Fictional Mastercard");
    assert_eq!(card.number, OLD_CARD_NUMBER);
    assert_eq!(card.legacy_fields.len(), 1);
    assert_eq!(history_len(&core, CARD_ID), 1);
    assert_durable(&core, &directory, CARD_ID);
}

#[test]
fn wifi_ssh_licence_and_custom_edits_keep_their_lineage() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, id) in [
        (ItemKind::WifiNetwork, WIFI_ID),
        (ItemKind::SshKey, SSH_ID),
        (ItemKind::SoftwareLicense, LICENSE_ID),
        (ItemKind::CustomRecord, CUSTOM_ID),
    ] {
        save(
            &mut core,
            ItemDraft::edit(kind, id, 3, "Edited title").with_tags(&["fresh-tag"]),
        )
        .unwrap_or_else(|error| panic!("{kind:?} edit failed: {error:?}"));
        assert_lineage_kept(&stored(&core, id));
        assert_eq!(history_len(&core, id), 1, "{kind:?}");
        assert_durable(&core, &directory, id);
    }
}

#[test]
fn a_document_edit_keeps_its_attachments_and_history_drops_them() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Document, DOCUMENT_ID, 3, "Renamed permit")
            .with_tags(&["fresh-tag"])
            .with_field("documentType", "Visa")
            .keeping("documentNumber"),
    )
    .expect("edited");
    let after = stored(&core, DOCUMENT_ID);
    assert_lineage_kept(&after);
    let TaggedItem::Document(ref document) = after else {
        panic!("not a document");
    };
    assert_eq!(document.attachments.len(), 1);
    assert_eq!(document.attachments[0].data, vec![1, 2, 3, 4]);
    assert_eq!(document.document_number, OLD_DOCUMENT_NUMBER);
    let payload = payload_of(&core);
    let captured = payload
        .history
        .iter()
        .find(|entry| entry.item.id() == DOCUMENT_ID)
        .expect("history entry");
    let TaggedItem::Document(ref old) = &captured.item else {
        panic!("not a document");
    };
    assert!(old.attachments.is_empty());
    assert_eq!(old.document_type, "Residence card");
    assert_durable(&core, &directory, DOCUMENT_ID);
}

#[test]
fn a_folder_given_on_an_edit_of_a_record_is_ignored_like_the_desktop() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Card, CARD_ID, 3, "Travel Card")
            .with_folder(SECOND_FOLDER_ID)
            .keeping("number")
            .keeping("securityCode"),
    )
    .expect("edited");
    assert_eq!(
        stored(&core, CARD_ID).metadata().item_folder_id(),
        Some(FOLDER_ID)
    );
}

#[test]
fn every_save_records_one_history_version_and_the_newest_holds_the_previous_values() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for round in 0..3_u32 {
        save(
            &mut core,
            ItemDraft::edit(
                ItemKind::WifiNetwork,
                WIFI_ID,
                3 + round,
                &format!("Title {round}"),
            )
            .keeping("password"),
        )
        .expect("edited");
        assert_eq!(history_len(&core, WIFI_ID), round as usize + 1);
    }
    let payload = payload_of(&core);
    let titles: Vec<String> = payload
        .history
        .iter()
        .filter(|entry| entry.item.id() == WIFI_ID)
        .map(|entry| entry.item.metadata().item_title().to_string())
        .collect();
    assert_eq!(titles, ["Home Router", "Title 0", "Title 1"]);
}

#[test]
fn a_create_records_no_history() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(&mut core, ItemDraft::new(ItemKind::Identity, "Fresh")).expect("saved");
    assert_eq!(history_len(&core, &summary.id), 0);
}

#[test]
fn the_search_index_follows_every_save() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let created = save(
        &mut core,
        ItemDraft::new(ItemKind::Identity, "Zanzibar Profile"),
    )
    .expect("saved");
    let found = core.search("zanzibar", None, 10).expect("search");
    assert_eq!(found, vec![created.clone()]);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Identity, &created.id, 1, "Quokka Profile"),
    )
    .expect("renamed");
    assert!(core
        .search("zanzibar", None, 10)
        .expect("search")
        .is_empty());
    assert_eq!(core.search("quokka", None, 10).expect("search").len(), 1);
    let favourite = core.items(None).expect("items");
    assert!(favourite.iter().any(|item| item.id == created.id));
}

#[test]
fn a_save_advances_the_epoch_once_and_ends_pending_fill_tickets() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let target =
        crate::test_support::target("test.example.app", &[crate::test_support::digest('a')]);
    let ticket = core
        .begin_release(std::time::Instant::now(), LOGIN_ID, &target)
        .expect("ticket");
    let epoch = core.epoch();
    save(&mut core, ItemDraft::new(ItemKind::Identity, "Anything")).expect("saved");
    assert_eq!(core.epoch(), epoch + 1);
    assert_eq!(
        core.redeem(std::time::Instant::now(), &ticket, &target)
            .err(),
        Some(crate::error::MobileError::ReleaseRefused)
    );
}
