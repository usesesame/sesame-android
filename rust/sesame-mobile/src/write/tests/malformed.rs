use crate::error::{MobileError, ValidationReason};
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::write_support::*;

const ALL_KINDS: [ItemKind; 9] = [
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

#[test]
fn an_unknown_field_key_is_refused_for_every_kind() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in ALL_KINDS {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe").with_field("notAField", "x"),
            invalid(ValidationReason::Unknown, "fields"),
        );
    }
}

#[test]
fn fields_belonging_to_another_kind_are_refused() {
    let cases = [
        (ItemKind::Card, "ssid"),
        (ItemKind::WifiNetwork, "brand"),
        (ItemKind::Identity, "notes"),
        (ItemKind::Login, "ssid"),
        (ItemKind::SecureNote, "notes"),
        (ItemKind::CustomRecord, "ssid"),
    ];
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, key) in cases {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe").with_field(key, "x"),
            invalid(ValidationReason::Unknown, "fields"),
        );
    }
}

#[test]
fn secrets_cannot_be_sent_as_plain_fields() {
    let cases = [
        (ItemKind::Card, "number"),
        (ItemKind::Card, "securityCode"),
        (ItemKind::WifiNetwork, "password"),
        (ItemKind::SshKey, "privateKey"),
        (ItemKind::SshKey, "passphrase"),
        (ItemKind::SoftwareLicense, "licenseKey"),
        (ItemKind::Document, "documentNumber"),
        (ItemKind::Login, "password"),
        (ItemKind::Login, "backupCodes"),
        (ItemKind::Login, "totp"),
    ];
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for (kind, key) in cases {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe").with_field(key, "x"),
            invalid(ValidationReason::Unknown, "fields"),
        );
    }
}

#[test]
fn a_repeated_field_key_is_refused_for_every_kind() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in ALL_KINDS {
        let key = match kind {
            ItemKind::Login => "username",
            ItemKind::Identity => "city",
            ItemKind::SecureNote => "content",
            _ => "notes",
        };
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe")
                .with_field(key, "one")
                .with_field(key, "two"),
            invalid(ValidationReason::Duplicate, "fields"),
        );
    }
}

#[test]
fn a_totp_value_on_a_record_kind_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in ALL_KINDS
        .into_iter()
        .filter(|kind| *kind != ItemKind::Login)
    {
        assert_rejected(
            &mut core,
            &directory,
            ItemDraft::new(kind, "Probe").with_totp(SEED),
            invalid(ValidationReason::Unknown, "totp"),
        );
    }
}

#[test]
fn flags_must_be_true_or_false() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::SecureNote, "Probe").with_field("locked", "yes"),
        invalid(ValidationReason::Invalid, "locked"),
    );
    assert_rejected(
        &mut core,
        &directory,
        ItemDraft::new(ItemKind::Login, "Probe").with_field("recoveryNotApplicable", "1"),
        invalid(ValidationReason::Invalid, "recoveryNotApplicable"),
    );
}

#[test]
fn custom_record_field_indexes_must_be_contiguous_and_well_formed() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let cases = [
        vec![("field:1:label", "Skips zero")],
        vec![("field:0:label", "A"), ("field:2:label", "C")],
        vec![("field:x:label", "A")],
        vec![("field:0:colour", "red")],
        vec![("field:0", "A")],
        vec![("field:-1:label", "A")],
        vec![("field:0:value", "no label")],
        vec![("field:99999999999:label", "A")],
    ];
    for fields in cases {
        let mut draft = ItemDraft::new(ItemKind::CustomRecord, "Probe");
        for (key, value) in &fields {
            draft = draft.with_field(key, value);
        }
        let before = snapshot(&core, &directory);
        let error = save(&mut core, draft).expect_err("refused");
        assert!(
            matches!(error, MobileError::Validation { .. }),
            "{fields:?}: {error:?}"
        );
        assert_untouched(&core, &directory, &before);
    }
}

#[test]
fn a_locked_session_refuses_every_write_without_touching_the_file() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.lock();
    let before = vault_bytes(&directory);
    assert_eq!(
        save(&mut core, ItemDraft::new(ItemKind::Identity, "Probe")).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.delete_item(IDENTITY_ID, 3).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.restore_item(IDENTITY_ID).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.set_favourite(IDENTITY_ID, true).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.add_tag(IDENTITY_ID, "tag").err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.remove_tag(IDENTITY_ID, "tag").err(),
        Some(MobileError::Locked)
    );
    assert_eq!(core.trash().err(), Some(MobileError::Locked));
    assert_eq!(core.folders().err(), Some(MobileError::Locked));
    assert_eq!(core.create_folder("New").err(), Some(MobileError::Locked));
    assert_eq!(
        core.rename_folder(FOLDER_ID, "New").err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.delete_folder(FOLDER_ID).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(
        core.set_item_folder(IDENTITY_ID, None).err(),
        Some(MobileError::Locked)
    );
    assert_eq!(core.history(IDENTITY_ID).err(), Some(MobileError::Locked));
    assert_eq!(
        core.restore_version(IDENTITY_ID, "version").err(),
        Some(MobileError::Locked)
    );
    assert_eq!(vault_bytes(&directory), before);
}

#[test]
fn more_than_a_thousand_fields_or_secrets_are_refused_for_every_kind() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for kind in ALL_KINDS {
        let mut many_fields = ItemDraft::new(kind, "Probe");
        for index in 0..1_001 {
            many_fields = many_fields.with_field(&format!("key-{index}"), "x");
        }
        assert_rejected(
            &mut core,
            &directory,
            many_fields,
            invalid(ValidationReason::TooMany, "fields"),
        );
        let mut many_secrets = ItemDraft::new(kind, "Probe");
        for index in 0..1_001 {
            many_secrets = many_secrets.with_secret(&format!("key-{index}"), "x");
        }
        assert_rejected(
            &mut core,
            &directory,
            many_secrets,
            invalid(ValidationReason::TooMany, "secrets"),
        );
    }
}
