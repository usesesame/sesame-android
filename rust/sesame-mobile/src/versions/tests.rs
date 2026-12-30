use sesame_core::types::{
    HistoryEntry as CoreHistoryEntry, HistoryOperation, Identity, TaggedItem,
};

use crate::error::MobileError;
use crate::search::ItemKind;
use crate::test_support::TestDir;
use crate::versions::VersionOperation;
use crate::write_support::*;

fn recorded(
    id: &str,
    template: &Identity,
    label: &str,
    days: u64,
    operation: HistoryOperation,
) -> CoreHistoryEntry {
    let mut identity = template.clone();
    identity.label = label.to_string();
    identity.revision = 2;
    CoreHistoryEntry {
        id: id.to_string(),
        item: TaggedItem::Identity(identity),
        captured_at: old_timestamp_in_days(days),
        operation,
    }
}

fn core_with_history(directory: &TestDir) -> crate::session::SessionCore {
    writable_core_with(directory, |payload| {
        payload.identities[0].label = "Live name".to_string();
        let live = payload.identities[0].clone();
        payload.history = vec![
            recorded("v-oldest", &live, "Name one", 3, HistoryOperation::Edit),
            recorded("v-middle", &live, "Name two", 2, HistoryOperation::Edit),
            recorded(
                "v-newest",
                &live,
                "Name three",
                1,
                HistoryOperation::Restore,
            ),
            recorded("v-expired", &live, "Name zero", 40, HistoryOperation::Edit),
        ];
    })
}

#[test]
fn history_lists_live_versions_newest_first_with_operation_and_changed_fields() {
    let directory = TestDir::new();
    let core = core_with_history(&directory);
    let entries = core.history(IDENTITY_ID).expect("history");
    let versions: Vec<&str> = entries.iter().map(|entry| entry.version.as_str()).collect();
    assert_eq!(versions, ["v-newest", "v-middle", "v-oldest"]);
    assert_eq!(entries[0].operation, VersionOperation::Restore);
    assert_eq!(entries[1].operation, VersionOperation::Edit);
    assert!(entries[0].captured_at > entries[1].captured_at);
    for entry in &entries {
        assert_eq!(entry.changed, ["label"]);
    }
}

#[test]
fn history_of_another_item_is_empty() {
    let directory = TestDir::new();
    let core = core_with_history(&directory);
    assert!(core.history(CARD_ID).expect("history").is_empty());
    assert!(core.history("missing").expect("history").is_empty());
}

#[test]
fn versions_saved_in_the_same_second_keep_their_order() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for round in 0..4_u32 {
        save(
            &mut core,
            ItemDraft::edit(
                ItemKind::Identity,
                IDENTITY_ID,
                3 + round,
                &format!("Name {round}"),
            ),
        )
        .expect("edited");
    }
    let expected: Vec<String> = payload_of(&core)
        .history
        .iter()
        .rev()
        .map(|entry| entry.id.clone())
        .collect();
    let listed: Vec<String> = core
        .history(IDENTITY_ID)
        .expect("history")
        .into_iter()
        .map(|entry| entry.version)
        .collect();
    assert_eq!(listed, expected);
}

#[test]
fn history_never_carries_secret_values() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Login, LOGIN_ID, 3, "Harbor Mail")
            .with_secret("password", "brand-new-secret")
            .with_totp(OTHER_SEED),
    )
    .expect("edited");
    let entries = core.history(LOGIN_ID).expect("history");
    assert_eq!(entries.len(), 1);
    let text = format!("{entries:?}");
    for needle in [
        OLD_LOGIN_PASSWORD,
        "brand-new-secret",
        SEED,
        OTHER_SEED,
        OLD_BACKUP_CODE,
    ] {
        assert!(!text.contains(needle), "{needle} leaked into {text}");
    }
    assert!(entries[0].changed.iter().any(|name| name == "password"));
}

#[test]
fn restoring_a_version_brings_back_its_values_and_records_the_replaced_state() {
    let directory = TestDir::new();
    let mut core = core_with_history(&directory);
    let epoch = core.epoch();
    let summary = core
        .restore_version(IDENTITY_ID, "v-middle")
        .expect("restored");
    assert_eq!(summary.id, IDENTITY_ID);
    assert_eq!(summary.title, "Name two");
    assert_eq!(core.epoch(), epoch + 1);
    let TaggedItem::Identity(ref identity) = stored(&core, IDENTITY_ID) else {
        panic!("not an identity");
    };
    assert_eq!(identity.label, "Name two");
    assert_eq!(identity.revision, 4);
    assert_eq!(identity.created_at, OLD_CREATED);
    let entries = core.history(IDENTITY_ID).expect("history");
    assert_eq!(entries[0].operation, VersionOperation::Restore);
    assert_eq!(entries.len(), 4);
    let payload = payload_of(&core);
    let latest = payload.history.last().expect("captured state");
    assert_eq!(latest.item.metadata().item_title(), "Live name");

    let again = reopened(&directory);
    assert_eq!(
        stored(&again, IDENTITY_ID).metadata().item_title(),
        "Name two"
    );
    assert_eq!(again.history(IDENTITY_ID).expect("history").len(), 4);
}

#[test]
fn a_restored_login_gets_its_earlier_password_back() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Login, LOGIN_ID, 3, "Harbor Mail")
            .with_secret("password", "brand-new-secret")
            .keeping("backupCodes"),
    )
    .expect("edited");
    let version = core.history(LOGIN_ID).expect("history")[0].version.clone();
    core.restore_version(LOGIN_ID, &version).expect("restored");
    assert_eq!(stored_login(&core, LOGIN_ID).password, OLD_LOGIN_PASSWORD);
    assert_eq!(
        stored_login(&reopened(&directory), LOGIN_ID).password,
        OLD_LOGIN_PASSWORD
    );
}

#[test]
fn restoring_a_document_version_keeps_the_current_attachments() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        ItemDraft::edit(ItemKind::Document, DOCUMENT_ID, 3, "Renamed permit")
            .keeping("documentNumber"),
    )
    .expect("edited");
    let version = core.history(DOCUMENT_ID).expect("history")[0]
        .version
        .clone();
    core.restore_version(DOCUMENT_ID, &version)
        .expect("restored");
    let TaggedItem::Document(ref document) = stored(&core, DOCUMENT_ID) else {
        panic!("not a document");
    };
    assert_eq!(document.title, "Residence Permit");
    assert_eq!(document.attachments.len(), 1);
}

#[test]
fn an_unknown_expired_foreign_or_deleted_version_is_refused_without_writing() {
    let directory = TestDir::new();
    let mut core = core_with_history(&directory);
    let before = snapshot(&core, &directory);
    for (id, version) in [
        (IDENTITY_ID, "no-such-version"),
        (IDENTITY_ID, "v-expired"),
        (CARD_ID, "v-newest"),
        ("missing", "v-newest"),
    ] {
        assert_eq!(
            core.restore_version(id, version).err(),
            Some(MobileError::ItemNotFound),
            "{id} {version}"
        );
    }
    assert_untouched(&core, &directory, &before);

    core.delete_item(IDENTITY_ID, 3).expect("deleted");
    assert_eq!(
        core.restore_version(IDENTITY_ID, "v-newest").err(),
        Some(MobileError::ItemNotFound)
    );
}

#[test]
fn an_old_password_stays_in_history_after_many_later_changes() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    for round in 0..30_u32 {
        save(
            &mut core,
            ItemDraft::edit(ItemKind::Login, LOGIN_ID, 3 + round, "Harbor login")
                .with_secret("password", &format!("fictional-password-{round}")),
        )
        .expect("edited");
        adjust(&mut core, |payload| {
            for version in &mut payload.history {
                version.captured_at -= 60;
            }
        });
    }

    let mut core = reopened(&directory);
    let oldest = core
        .history(LOGIN_ID)
        .expect("history")
        .last()
        .map(|entry| entry.version.clone())
        .expect("oldest version");
    core.restore_version(LOGIN_ID, &oldest).expect("restored");
    assert_eq!(stored_login(&core, LOGIN_ID).password, OLD_LOGIN_PASSWORD);
}
