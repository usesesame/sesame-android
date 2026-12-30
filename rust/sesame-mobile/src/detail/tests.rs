use std::time::Instant;

use super::*;
use crate::fixtures::{
    add_detail_extras, ALL_KINDS_CARD_ID, ALL_KINDS_CUSTOM_RECORD_ID, ALL_KINDS_DOCUMENT_ID,
    ALL_KINDS_IDENTITY_ID, ALL_KINDS_LICENSE_ID, ALL_KINDS_LOCKED_SECURE_NOTE_ID,
    ALL_KINDS_LOGIN_ID, ALL_KINDS_SECURE_NOTE_ID, ALL_KINDS_SSH_KEY_ID, ALL_KINDS_WIFI_ID,
    DETAIL_GAP_CARD_ID, DETAIL_PLAIN_LOGIN_ID, DETAIL_TRASHED_LOGIN_ID,
    DETAIL_UNUSABLE_TOTP_LOGIN_ID, NEEDLE_CARD_NUMBER, NEEDLE_CUSTOM_FIELD_VALUE,
    NEEDLE_LOGIN_NOTES, NEEDLE_SECURE_NOTE_CONTENT, SLOT_NEEDLES,
};
use crate::test_support::{unlocked_details_core, TestDir};
use sesame_core::secret_fields::secret_keys;
use sesame_core::types::{Passkey, VaultPayload};

fn payload() -> VaultPayload {
    let mut payload = VaultPayload::default();
    add_detail_extras(&mut payload);
    payload
}

fn detail_for(payload: &VaultPayload, id: &str) -> ItemDetail {
    let item = payload
        .item_views()
        .into_iter()
        .find(|item| item.id() == id)
        .expect("fixture item");
    detail_of(&item, &payload.folders)
}

fn field_keys(detail: &ItemDetail) -> Vec<&str> {
    detail
        .fields
        .iter()
        .map(|field| field.key.as_str())
        .collect()
}

fn slot_keys(detail: &ItemDetail) -> Vec<&str> {
    detail
        .secrets
        .iter()
        .map(|slot| slot.key.as_str())
        .collect()
}

fn field_value<'a>(detail: &'a ItemDetail, key: &str) -> Option<&'a str> {
    detail
        .fields
        .iter()
        .find(|field| field.key == key)
        .map(|field| field.value.as_str())
}

#[test]
fn each_kind_exposes_exactly_its_non_secret_fields_and_secret_slots() {
    let payload = payload();
    let expected: [(&str, ItemKind, &[&str], &[&str]); 10] = [
        (
            ALL_KINDS_LOGIN_ID,
            ItemKind::Login,
            &[
                "username",
                "email",
                "url",
                "urls",
                "recoveryEmail",
                "recoveryPhone",
                "backupCodeCount",
                "notes",
            ],
            &["password", "backupCodes", "legacy:0"],
        ),
        (
            ALL_KINDS_IDENTITY_ID,
            ItemKind::Identity,
            &[
                "fullName",
                "email",
                "phone",
                "addressLine1",
                "addressLine2",
                "city",
                "region",
                "postalCode",
                "country",
            ],
            &["legacy:0"],
        ),
        (
            ALL_KINDS_SECURE_NOTE_ID,
            ItemKind::SecureNote,
            &["content"],
            &["legacy:0"],
        ),
        (
            ALL_KINDS_LOCKED_SECURE_NOTE_ID,
            ItemKind::SecureNote,
            &[],
            &["content"],
        ),
        (
            ALL_KINDS_CARD_ID,
            ItemKind::Card,
            &[
                "cardholderName",
                "expiryMonth",
                "expiryYear",
                "brand",
                "notes",
            ],
            &["number", "securityCode", "legacy:0"],
        ),
        (
            ALL_KINDS_WIFI_ID,
            ItemKind::WifiNetwork,
            &["ssid", "securityType", "notes"],
            &["password"],
        ),
        (
            ALL_KINDS_SSH_KEY_ID,
            ItemKind::SshKey,
            &["keyType", "publicKey", "notes"],
            &["privateKey", "passphrase"],
        ),
        (
            ALL_KINDS_LICENSE_ID,
            ItemKind::SoftwareLicense,
            &["productName", "purchasedFrom", "purchaseDate", "notes"],
            &["licenseKey"],
        ),
        (
            ALL_KINDS_DOCUMENT_ID,
            ItemKind::Document,
            &[
                "documentType",
                "issuingAuthority",
                "issueDate",
                "expiryDate",
                "attachmentCount",
                "notes",
            ],
            &["documentNumber"],
        ),
        (
            ALL_KINDS_CUSTOM_RECORD_ID,
            ItemKind::CustomRecord,
            &["field:0", "notes"],
            &["field:1"],
        ),
    ];
    for (id, kind, fields, slots) in expected {
        let detail = detail_for(&payload, id);
        assert_eq!(detail.kind, kind, "{id}");
        assert_eq!(field_keys(&detail), fields, "{id} fields");
        assert_eq!(slot_keys(&detail), slots, "{id} slots");
    }
}

#[test]
fn the_login_detail_carries_its_metadata_and_counts() {
    let payload = payload();
    let detail = detail_for(&payload, ALL_KINDS_LOGIN_ID);
    assert_eq!(detail.id, ALL_KINDS_LOGIN_ID);
    assert_eq!(detail.title, "Harbor Mail");
    assert_eq!(detail.revision, 1);
    assert!(detail.favourite);
    assert_eq!(detail.folder_id.as_deref(), Some("folder-travel"));
    assert_eq!(detail.folder_name.as_deref(), Some("Travel Desk"));
    assert_eq!(detail.tags, vec!["daily".to_string()]);
    assert!(detail.has_totp);
    assert_eq!(field_value(&detail, "backupCodeCount"), Some("2"));
    assert_eq!(field_value(&detail, "notes"), Some(NEEDLE_LOGIN_NOTES));
    assert_eq!(
        field_value(&detail, "urls"),
        Some("https://spare.example.test/needleloginextraurl")
    );
    assert!(detail.secrets.iter().all(|slot| slot.filled));
}

#[test]
fn only_logins_with_a_stored_seed_report_a_totp() {
    let payload = payload();
    assert!(!detail_for(&payload, DETAIL_PLAIN_LOGIN_ID).has_totp);
    assert!(detail_for(&payload, DETAIL_UNUSABLE_TOTP_LOGIN_ID).has_totp);
    for id in [
        ALL_KINDS_CARD_ID,
        ALL_KINDS_WIFI_ID,
        ALL_KINDS_DOCUMENT_ID,
        ALL_KINDS_CUSTOM_RECORD_ID,
    ] {
        assert!(!detail_for(&payload, id).has_totp, "{id}");
    }
}

#[test]
fn a_slot_with_nothing_stored_is_listed_as_unfilled() {
    let payload = payload();
    let card = detail_for(&payload, DETAIL_GAP_CARD_ID);
    let filled: Vec<(&str, bool)> = card
        .secrets
        .iter()
        .map(|slot| (slot.key.as_str(), slot.filled))
        .collect();
    assert_eq!(filled, vec![("number", true), ("securityCode", false)]);
    let plain = detail_for(&payload, DETAIL_PLAIN_LOGIN_ID);
    assert!(plain.secrets.iter().all(|slot| !slot.filled));
}

#[test]
fn labels_come_only_from_the_users_own_custom_and_imported_fields() {
    let payload = payload();
    let record = detail_for(&payload, ALL_KINDS_CUSTOM_RECORD_ID);
    assert_eq!(record.fields[0].label, "Locker row");
    assert_eq!(record.fields[0].value, NEEDLE_CUSTOM_FIELD_VALUE);
    assert_eq!(record.secrets[0].label, "Spare code");
    let login = detail_for(&payload, ALL_KINDS_LOGIN_ID);
    assert_eq!(login.secrets[2].label, "Imported field");
    assert!(login.fields.iter().all(|field| field.label.is_empty()));
}

#[test]
fn a_locked_note_keeps_its_content_in_a_slot_and_an_open_note_shows_it() {
    let payload = payload();
    let open = detail_for(&payload, ALL_KINDS_SECURE_NOTE_ID);
    assert_eq!(
        field_value(&open, "content"),
        Some(NEEDLE_SECURE_NOTE_CONTENT)
    );
    assert!(!slot_keys(&open).contains(&"content"));
    let locked = detail_for(&payload, ALL_KINDS_LOCKED_SECURE_NOTE_ID);
    assert!(field_value(&locked, "content").is_none());
    assert_eq!(slot_keys(&locked), vec!["content"]);
    assert!(locked.secrets[0].filled);
}

#[test]
fn the_slot_keys_match_the_cores_own_list_for_every_item() {
    let payload = payload();
    for item in payload.item_views() {
        let ours: Vec<String> = collect(&item)
            .slots
            .into_iter()
            .map(|slot| slot.key)
            .filter(|key| key != BACKUP_CODES)
            .collect();
        let theirs = match &item {
            TaggedItem::Login(value) => secret_keys(value),
            TaggedItem::Identity(value) => secret_keys(value),
            TaggedItem::SecureNote(value) => secret_keys(value),
            TaggedItem::Card(value) => secret_keys(value),
            TaggedItem::WifiNetwork(value) => secret_keys(value),
            TaggedItem::SshKey(value) => secret_keys(value),
            TaggedItem::SoftwareLicense(value) => secret_keys(value),
            TaggedItem::Document(value) => secret_keys(value),
            TaggedItem::CustomRecord(value) => secret_keys(value),
        };
        assert_eq!(ours, theirs, "{}", item.id());
    }
}

#[test]
fn no_detail_holds_a_secret_slot_value_a_seed_or_attachment_bytes() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    let payload = payload();
    let items = payload.item_views();
    assert_eq!(items.len(), 14);
    for item in items {
        let detail = core.item_detail(item.id()).expect("detail");
        let text = format!("{detail:?}").to_lowercase();
        for needle in SLOT_NEEDLES {
            assert!(
                !text.contains(&needle.to_lowercase()),
                "{} leaked {needle}",
                item.id()
            );
        }
    }
}

#[test]
fn the_needle_scan_finds_a_secret_when_one_is_planted_in_a_field() {
    let mut payload = payload();
    payload.cards[0].notes = NEEDLE_CARD_NUMBER.to_string();
    let detail = detail_for(&payload, ALL_KINDS_CARD_ID);
    let text = format!("{detail:?}").to_lowercase();
    assert!(text.contains(NEEDLE_CARD_NUMBER));
    assert!(SLOT_NEEDLES.contains(&NEEDLE_CARD_NUMBER));
}

#[test]
fn detail_needs_no_grant_and_refuses_deleted_unknown_and_locked() {
    let directory = TestDir::new();
    let mut core = unlocked_details_core(&directory, Instant::now());
    core.advance_epoch();
    assert!(core.item_detail(ALL_KINDS_LOGIN_ID).is_ok());
    assert!(matches!(
        core.item_detail(DETAIL_TRASHED_LOGIN_ID),
        Err(MobileError::ItemNotFound)
    ));
    assert!(matches!(
        core.item_detail("missing"),
        Err(MobileError::ItemNotFound)
    ));
    core.lock();
    assert!(matches!(
        core.item_detail(ALL_KINDS_LOGIN_ID),
        Err(MobileError::Locked)
    ));
}

#[test]
fn a_login_lists_its_passkeys_without_the_private_key() {
    let mut payload = payload();
    let entry = payload
        .entries
        .iter_mut()
        .find(|entry| entry.id == ALL_KINDS_LOGIN_ID)
        .expect("login");
    entry.url = "https://harbor.example.test/login".to_string();
    entry.username = "river".to_string();
    for (rp_id, username) in [
        ("harbor.example.test", ""),
        ("id.example.test", "river-two"),
    ] {
        let mut passkey = Passkey::default();
        passkey.credential_id = "fictional-credential".to_string();
        passkey.rp_id = rp_id.to_string();
        passkey.username = username.to_string();
        passkey.private_key = "fictional-passkey-private-key".to_string();
        passkey.created_at = 1_780_000_000;
        entry.passkeys.push(passkey);
    }
    let detail = detail_for(&payload, ALL_KINDS_LOGIN_ID);
    assert_eq!(
        detail.passkeys,
        [
            LoginPasskey {
                username: "river".to_string(),
                other_site: None,
                created_at: 1_780_000_000,
            },
            LoginPasskey {
                username: "river-two".to_string(),
                other_site: Some("id.example.test".to_string()),
                created_at: 1_780_000_000,
            },
        ]
    );
    let shown = format!("{detail:?}");
    assert!(!shown.contains("fictional-passkey-private-key"));
    assert!(!shown.contains("fictional-credential"));
    assert!(!slot_keys(&detail)
        .iter()
        .any(|key| key.to_lowercase().contains("passkey")));
}
