use std::time::Instant;

use crate::error::{MobileError, ValidationReason};
use crate::fixtures::FIXTURE_PASSWORD;
use crate::search::ItemKind;
use crate::test_support::{unlocked_all_kinds_core, TestDir};

fn document(core: &mut crate::session::SessionCore) -> String {
    let id = core.items(Some(ItemKind::Document)).expect("documents")[0]
        .id
        .clone();
    let payload = core.open_payload().expect("payload");
    let mut next = (*payload).clone();
    drop(payload);
    for document in &mut next.documents {
        document.attachments.clear();
    }
    core.commit(next).expect("empty attachments");
    id
}

#[test]
fn attachment_bytes_need_presence_and_survive_reopen() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let before = core.item_detail(&id).expect("detail");
    let added = core
        .add_document_attachment(
            &id,
            before.revision,
            "fictional.txt",
            "text/plain",
            b"fictional attachment",
        )
        .expect("added");
    assert_eq!(added.revision, before.revision + 1);
    let attachments = core.document_attachments(&id).expect("metadata");
    assert_eq!(attachments.len(), 1);
    assert_eq!(attachments[0].filename, "fictional.txt");
    assert_eq!(attachments[0].size_bytes, 20);
    assert_eq!(
        core.read_document_attachment(Instant::now(), &id, &attachments[0].id, added.revision),
        Err(MobileError::PresenceRequired)
    );
    core.grant_presence(Instant::now(), FIXTURE_PASSWORD.as_bytes())
        .expect("presence");
    assert_eq!(
        core.read_document_attachment(Instant::now(), &id, &attachments[0].id, added.revision)
            .expect("read"),
        b"fictional attachment"
    );
    let reopened = crate::session::SessionCore::open(
        &directory.path("vault.sesame").to_string_lossy(),
        FIXTURE_PASSWORD.as_bytes(),
    )
    .expect("reopened");
    assert_eq!(
        reopened
            .read_document_attachment(Instant::now(), &id, &attachments[0].id, added.revision)
            .expect("persisted"),
        b"fictional attachment"
    );
}

#[test]
fn stale_wrong_target_and_locked_attachment_operations_write_nothing() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let revision = core.item_detail(&id).expect("detail").revision;
    let before = std::fs::read(directory.path("vault.sesame")).expect("vault");
    assert_eq!(
        core.add_document_attachment(
            &id,
            revision + 1,
            "fictional.txt",
            "text/plain",
            b"fictional"
        )
        .unwrap_err(),
        MobileError::RevisionConflict
    );
    let login = core.items(Some(ItemKind::Login)).expect("logins")[0]
        .id
        .clone();
    assert_eq!(
        core.document_attachments(&login).unwrap_err(),
        MobileError::WrongKind
    );
    assert_eq!(
        core.remove_document_attachment(&id, "missing", revision)
            .unwrap_err(),
        MobileError::ItemNotFound
    );
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("unchanged"),
        before
    );
    core.lock();
    assert_eq!(
        core.document_attachments(&id).unwrap_err(),
        MobileError::Locked
    );
    assert_eq!(
        core.add_document_attachment(&id, revision, "fictional.txt", "text/plain", b"fictional")
            .unwrap_err(),
        MobileError::Locked
    );
}

#[test]
fn attachment_validation_refuses_empty_oversized_and_path_names() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let revision = core.item_detail(&id).expect("detail").revision;
    for name in [
        "",
        "../fictional",
        "fictional/name",
        "fictional\\name",
        "fictional\nname",
    ] {
        assert!(matches!(
            core.add_document_attachment(&id, revision, name, "text/plain", b"fictional"),
            Err(MobileError::Validation { .. })
        ));
    }
    assert_eq!(
        core.add_document_attachment(&id, revision, "fictional.txt", "text/plain", b"")
            .unwrap_err(),
        MobileError::invalid(ValidationReason::Required, "attachment")
    );
    assert_eq!(
        core.add_document_attachment(
            &id,
            revision,
            "fictional.txt",
            "text/plain",
            &vec![0; 5 * 1024 * 1024 + 1]
        )
        .unwrap_err(),
        MobileError::invalid(ValidationReason::TooLong, "attachment")
    );
    assert!(core.document_attachments(&id).expect("empty").is_empty());
}

#[test]
fn removing_an_attachment_checks_revision_and_invalidates_presence() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let revision = core.item_detail(&id).expect("detail").revision;
    let added = core
        .add_document_attachment(&id, revision, "fictional.txt", "text/plain", b"fictional")
        .expect("added");
    let attachment = core.document_attachments(&id).expect("list")[0].id.clone();
    assert_eq!(
        core.remove_document_attachment(&id, &attachment, revision)
            .unwrap_err(),
        MobileError::RevisionConflict
    );
    core.grant_presence(Instant::now(), FIXTURE_PASSWORD.as_bytes())
        .expect("presence");
    let removed = core
        .remove_document_attachment(&id, &attachment, added.revision)
        .expect("removed");
    assert_eq!(removed.revision, added.revision + 1);
    assert!(core.document_attachments(&id).expect("empty").is_empty());
    assert_eq!(
        core.require_presence(Instant::now()),
        Err(MobileError::PresenceRequired)
    );
}

#[test]
fn the_attachment_limit_and_failed_commit_keep_the_vault_unchanged() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let mut revision = core.item_detail(&id).expect("detail").revision;
    for _ in 0..5 {
        revision = core
            .add_document_attachment(&id, revision, "fictional.txt", "text/plain", b"fictional")
            .expect("added")
            .revision;
    }
    let before = std::fs::read(directory.path("vault.sesame")).expect("vault");
    assert_eq!(
        core.add_document_attachment(&id, revision, "fictional.txt", "text/plain", b"fictional")
            .unwrap_err(),
        MobileError::invalid(ValidationReason::TooMany, "attachments")
    );
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("unchanged"),
        before
    );
    let attachment = core.document_attachments(&id).expect("list")[0].id.clone();
    let path = directory.path("vault.sesame");
    let saved = directory.path("saved.sesame");
    std::fs::rename(&path, &saved).expect("saved");
    std::fs::create_dir(&path).expect("obstruction");
    assert!(core
        .remove_document_attachment(&id, &attachment, revision)
        .is_err());
    std::fs::remove_dir(&path).expect("removed");
    std::fs::rename(saved, &path).expect("restored");
    assert_eq!(core.document_attachments(&id).expect("unchanged").len(), 5);
    assert_eq!(core.item_detail(&id).expect("revision").revision, revision);
    assert_eq!(std::fs::read(path).expect("unchanged file"), before);
}

#[test]
fn attachment_reads_refuse_stale_missing_expired_and_removed_values() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    let id = document(&mut core);
    let before = core.item_detail(&id).expect("detail");
    let added = core
        .add_document_attachment(
            &id,
            before.revision,
            "fictional.txt",
            "text/plain",
            b"fictional",
        )
        .expect("added");
    let attachment = core.document_attachments(&id).expect("list")[0].id.clone();
    let now = Instant::now();
    core.grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .expect("presence");
    assert_eq!(
        core.read_document_attachment(now, &id, &attachment, before.revision),
        Err(MobileError::RevisionConflict)
    );
    assert_eq!(
        core.read_document_attachment(now, &id, "missing", added.revision),
        Err(MobileError::ItemNotFound)
    );
    assert_eq!(
        core.read_document_attachment(
            now + crate::presence::PRESENCE_LIFETIME,
            &id,
            &attachment,
            added.revision
        ),
        Err(MobileError::PresenceRequired)
    );
    let removed = core
        .remove_document_attachment(&id, &attachment, added.revision)
        .expect("removed");
    core.grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .expect("presence");
    assert_eq!(
        core.read_document_attachment(now, &id, &attachment, removed.revision),
        Err(MobileError::ItemNotFound)
    );
}
