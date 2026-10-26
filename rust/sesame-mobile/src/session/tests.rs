use super::*;
use crate::fixtures::{
    fixture_login_id, fixture_login_password, FIXTURE_FIRST_PASSWORD, FIXTURE_FIRST_URL,
    FIXTURE_FIRST_USERNAME, FIXTURE_PASSWORD, FIXTURE_VAULT_NAME,
};
use crate::test_support::{digest, fixture_bytes, target, unlocked_core, write_fixture, TestDir};
use sesame_core::storage::{commit_payload_change, payload_with_saved_login};
use sesame_core::types::{SecureNote, VaultEntry, VaultPayload};

fn app() -> FillTarget {
    target("test.example.app", &[digest('a'), digest('b')])
}

fn first_id() -> String {
    fixture_login_id(1)
}

fn edit_payload(core: &mut SessionCore, change: impl FnOnce(&mut VaultPayload)) {
    let vault = core.vault.as_mut().expect("unlocked vault");
    let mut payload = (*vault.open_payload().expect("payload")).clone();
    change(&mut payload);
    commit_payload_change(vault, payload).expect("committed payload");
}

fn login(id: &str, title: &str) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = id.to_string();
    entry.title = title.to_string();
    entry.revision = 1;
    entry
}

#[test]
fn unlock_lists_the_fixture_logins_in_order() {
    let directory = TestDir::new();
    let core = unlocked_core(&directory);
    assert!(!core.is_locked());
    assert_eq!(core.vault_name().ok().as_deref(), Some(FIXTURE_VAULT_NAME));
    let logins = core.logins().expect("logins");
    let rows: Vec<(String, String, String, String)> = logins
        .into_iter()
        .map(|login| (login.id, login.title, login.username, login.site))
        .collect();
    let expected = vec![
        (
            fixture_login_id(1),
            "Example Login".to_string(),
            FIXTURE_FIRST_USERNAME.to_string(),
            "login.example.test".to_string(),
        ),
        (
            fixture_login_id(2),
            "Fictional Service 0002".to_string(),
            "user0002@example.test".to_string(),
            "service0002.example.test".to_string(),
        ),
        (
            fixture_login_id(3),
            "Fictional Service 0003".to_string(),
            "user0003@example.test".to_string(),
            "service0003.example.test".to_string(),
        ),
    ];
    assert_eq!(rows, expected);
    assert_eq!(FIXTURE_FIRST_URL, "https://login.example.test");
}

#[test]
fn logins_sort_by_lowercase_title_then_id_and_skip_other_items() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries.clear();
        payload.entries.push(login("id-c", "bravo"));
        payload.entries.push(login("id-b", "Alpha"));
        payload.entries.push(login("id-a", "alpha"));
        payload.entries.push(login("id-d", "Zulu"));
        let mut note = SecureNote::default();
        note.id = "note-1".to_string();
        note.title = "Aardvark note".to_string();
        payload.secure_notes.push(note);
    });
    let ids: Vec<String> = core
        .logins()
        .expect("logins")
        .into_iter()
        .map(|login| login.id)
        .collect();
    assert_eq!(ids, ["id-a", "id-b", "id-c", "id-d"].map(String::from));
}

#[test]
fn a_login_without_a_url_has_an_empty_site() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries = vec![login("id-a", "No site")];
    });
    let logins = core.logins().expect("logins");
    assert_eq!(logins.len(), 1);
    assert_eq!(logins[0].site, "");
}

#[test]
fn unlock_writes_nothing() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    let modified = std::fs::metadata(&path)
        .and_then(|meta| meta.modified())
        .expect("mtime");
    let session = VaultSession::unlock(path.clone(), FIXTURE_PASSWORD.as_bytes().to_vec());
    assert!(session.is_ok());
    assert_eq!(std::fs::read(&path).expect("bytes"), fixture_bytes());
    assert_eq!(
        std::fs::metadata(&path)
            .and_then(|meta| meta.modified())
            .expect("mtime"),
        modified
    );
    assert_eq!(directory.file_count(), 1);
}

#[test]
fn a_wrong_password_and_a_damaged_file_both_fail_to_unlock() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    let wrong = VaultSession::unlock(path.clone(), b"fictional wrong password".to_vec());
    assert!(matches!(wrong, Err(MobileError::UnlockFailed)));

    let bytes = fixture_bytes();
    let damaged = directory.path("damaged.sesame");
    std::fs::write(&damaged, &bytes[..bytes.len() / 2]).expect("damaged file");
    let result = VaultSession::unlock(
        damaged.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    );
    assert!(matches!(result, Err(MobileError::UnlockFailed)));

    let missing = directory.path("missing.sesame");
    let result = VaultSession::unlock(
        missing.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    );
    assert!(matches!(result, Err(MobileError::UnlockFailed)));

    let garbage = directory.path("garbage.sesame");
    std::fs::write(&garbage, b"not a vault").expect("garbage file");
    let result = VaultSession::unlock(
        garbage.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    );
    assert!(matches!(result, Err(MobileError::UnlockFailed)));
}

#[test]
fn unlock_rejects_empty_oversized_and_non_utf8_passwords() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    for bad in [Vec::new(), vec![b'a'; 4097], vec![0xff, 0xfe, 0xfd]] {
        let result = VaultSession::unlock(path.clone(), bad);
        assert!(matches!(result, Err(MobileError::InvalidInput)));
    }
}

#[test]
fn a_ticket_releases_the_username_and_password_once() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    let released = core.redeem(now, &ticket, &app()).expect("released");
    assert_eq!(released.username, FIXTURE_FIRST_USERNAME.as_bytes());
    assert_eq!(released.password, FIXTURE_FIRST_PASSWORD.as_bytes());
    let replay = core.redeem(now, &ticket, &app());
    assert!(matches!(replay, Err(MobileError::ReleaseRefused)));
}

#[test]
fn tickets_are_32_lowercase_hex_characters_and_distinct() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let first = core.begin_release(now, &first_id(), &app()).expect("first");
    let second = core
        .begin_release(now, &first_id(), &app())
        .expect("second");
    for ticket in [&first, &second] {
        assert_eq!(ticket.len(), 32);
        assert!(ticket
            .bytes()
            .all(|byte| byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte)));
    }
    assert_ne!(first, second);
}

#[test]
fn a_cancelled_ticket_is_refused_and_cancel_is_silent_otherwise() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    core.cancel(&ticket);
    core.cancel(&ticket);
    core.cancel("not a ticket");
    let result = core.redeem(now, &ticket, &app());
    assert!(matches!(result, Err(MobileError::ReleaseRefused)));
}

#[test]
fn an_expired_ticket_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let start = Instant::now();
    let late = core
        .begin_release(start, &first_id(), &app())
        .expect("ticket");
    let at_deadline = core
        .begin_release(start, &first_id(), &app())
        .expect("ticket");
    let in_time = core
        .begin_release(start, &first_id(), &app())
        .expect("ticket");
    let result = core.redeem(start + Duration::from_secs(121), &late, &app());
    assert!(matches!(result, Err(MobileError::ReleaseRefused)));
    let result = core.redeem(start + Duration::from_secs(120), &at_deadline, &app());
    assert!(matches!(result, Err(MobileError::ReleaseRefused)));
    let result = core.redeem(start + Duration::from_secs(119), &in_time, &app());
    assert!(result.is_ok());
}

#[test]
fn an_expired_refusal_burns_the_ticket() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let start = Instant::now();
    let ticket = core
        .begin_release(start, &first_id(), &app())
        .expect("ticket");
    assert!(core
        .redeem(start + Duration::from_secs(500), &ticket, &app())
        .is_err());
    assert!(core.redeem(start, &ticket, &app()).is_err());
}

#[test]
fn lock_clears_tickets_and_refuses_every_other_call() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    core.lock();
    assert!(core.is_locked());
    assert!(core.pending.is_empty());
    assert!(matches!(core.vault_name(), Err(MobileError::Locked)));
    assert!(matches!(core.logins(), Err(MobileError::Locked)));
    assert!(matches!(
        core.begin_release(now, &first_id(), &app()),
        Err(MobileError::Locked)
    ));
    assert!(matches!(
        core.redeem(now, &ticket, &app()),
        Err(MobileError::Locked)
    ));
    core.cancel(&ticket);
    core.lock();
    assert!(core.is_locked());
}

#[test]
fn the_exported_session_locks_and_stays_locked() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    let session =
        VaultSession::unlock(path.clone(), FIXTURE_PASSWORD.as_bytes().to_vec()).expect("session");
    assert!(!session.is_locked());
    let ticket = session.begin_release(first_id(), app()).expect("ticket");
    session.lock();
    assert!(session.is_locked());
    assert!(matches!(session.vault_name(), Err(MobileError::Locked)));
    assert!(matches!(session.logins(), Err(MobileError::Locked)));
    assert!(matches!(
        session.begin_release(first_id(), app()),
        Err(MobileError::Locked)
    ));
    assert!(matches!(
        session.redeem(ticket.clone(), app()),
        Err(MobileError::Locked)
    ));
    session.cancel(ticket);
    session.lock();
    assert!(session.is_locked());
}

#[test]
fn a_ticket_from_an_earlier_session_is_refused_after_unlocking_again() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    let first =
        VaultSession::unlock(path.clone(), FIXTURE_PASSWORD.as_bytes().to_vec()).expect("first");
    let ticket = first.begin_release(first_id(), app()).expect("ticket");
    first.lock();
    let second = VaultSession::unlock(path, FIXTURE_PASSWORD.as_bytes().to_vec()).expect("second");
    assert!(matches!(
        second.redeem(ticket, app()),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_ticket_from_an_earlier_epoch_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    core.epoch += 1;
    assert!(matches!(
        core.redeem(now, &ticket, &app()),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_different_package_is_refused_and_burns_the_ticket() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    let other = target("test.example.other", &[digest('a'), digest('b')]);
    assert!(matches!(
        core.redeem(now, &ticket, &other),
        Err(MobileError::ReleaseRefused)
    ));
    assert!(matches!(
        core.redeem(now, &ticket, &app()),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_different_digest_set_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    for presented in [
        vec![digest('a')],
        vec![digest('a'), digest('b'), digest('c')],
        vec![digest('a'), digest('c')],
    ] {
        let ticket = core
            .begin_release(now, &first_id(), &app())
            .expect("ticket");
        let result = core.redeem(now, &ticket, &target("test.example.app", &presented));
        assert!(matches!(result, Err(MobileError::ReleaseRefused)));
    }
}

#[test]
fn the_same_digests_in_another_order_or_case_are_accepted() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    let reordered = target("test.example.app", &[digest('B'), digest('a'), digest('A')]);
    assert!(core.redeem(now, &ticket, &reordered).is_ok());
}

#[test]
fn an_unknown_or_non_login_item_is_not_found() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        let mut note = SecureNote::default();
        note.id = "note-1".to_string();
        note.title = "Fictional note".to_string();
        payload.secure_notes.push(note);
    });
    let now = Instant::now();
    for id in ["missing-id", "note-1", ""] {
        assert!(matches!(
            core.begin_release(now, id, &app()),
            Err(MobileError::ItemNotFound)
        ));
    }
    assert!(core.pending.is_empty());
}

#[test]
fn a_changed_item_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    edit_payload(&mut core, |payload| {
        let mut updated = payload.entries[0].clone();
        updated.password = "Fictional-Pass-Changed".to_string();
        *payload = payload_with_saved_login(payload, updated, None, 10).expect("saved login");
    });
    assert!(matches!(
        core.redeem(now, &ticket, &app()),
        Err(MobileError::ReleaseRefused)
    ));
    let fresh = core
        .begin_release(now, &first_id(), &app())
        .expect("fresh ticket");
    assert!(core.redeem(now, &fresh, &app()).is_ok());
}

#[test]
fn a_deleted_or_replaced_item_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let deleted = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    let replaced = core
        .begin_release(now, &fixture_login_id(2), &app())
        .expect("ticket");
    edit_payload(&mut core, |payload| {
        payload
            .entries
            .retain(|entry| entry.id != fixture_login_id(1) && entry.id != fixture_login_id(2));
        let mut note = SecureNote::default();
        note.id = fixture_login_id(2);
        note.title = "Now a note".to_string();
        payload.secure_notes.push(note);
    });
    assert!(matches!(
        core.redeem(now, &deleted, &app()),
        Err(MobileError::ReleaseRefused)
    ));
    assert!(matches!(
        core.redeem(now, &replaced, &app()),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn only_eight_tickets_can_be_pending() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let tickets: Vec<String> = (0..8)
        .map(|_| {
            core.begin_release(now, &first_id(), &app())
                .expect("ticket")
        })
        .collect();
    assert!(matches!(
        core.begin_release(now, &first_id(), &app()),
        Err(MobileError::TooManyPendingReleases)
    ));
    core.cancel(&tickets[0]);
    assert!(core.begin_release(now, &first_id(), &app()).is_ok());
    assert!(matches!(
        core.begin_release(now, &first_id(), &app()),
        Err(MobileError::TooManyPendingReleases)
    ));
    assert!(core.redeem(now, &tickets[1], &app()).is_ok());
    assert!(core.begin_release(now, &first_id(), &app()).is_ok());
}

#[test]
fn expired_tickets_are_pruned_before_the_cap_applies() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let start = Instant::now();
    for _ in 0..8 {
        core.begin_release(start, &first_id(), &app())
            .expect("ticket");
    }
    let later = start + Duration::from_secs(120);
    assert!(core.begin_release(later, &first_id(), &app()).is_ok());
    assert_eq!(core.pending.len(), 1);
}

#[test]
fn invalid_targets_are_rejected_at_begin_and_refused_at_redeem() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let bad_targets = [
        target("", &[digest('a')]),
        target("nodots", &[digest('a')]),
        target("test.example app", &[digest('a')]),
        target("test.example.app", &[]),
        target("test.example.app", &["abc".to_string()]),
        target("test.example.app", &[format!("{}z", "a".repeat(63))]),
    ];
    for bad in &bad_targets {
        assert!(matches!(
            core.begin_release(now, &first_id(), bad),
            Err(MobileError::InvalidInput)
        ));
    }
    assert!(core.pending.is_empty());
    for bad in &bad_targets {
        let ticket = core
            .begin_release(now, &first_id(), &app())
            .expect("ticket");
        assert!(matches!(
            core.redeem(now, &ticket, bad),
            Err(MobileError::ReleaseRefused)
        ));
        assert!(matches!(
            core.redeem(now, &ticket, &app()),
            Err(MobileError::ReleaseRefused)
        ));
    }
}

#[test]
fn an_unknown_ticket_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let result = core.redeem(Instant::now(), &"0".repeat(32), &app());
    assert!(matches!(result, Err(MobileError::ReleaseRefused)));
}

#[test]
fn every_fixture_password_matches_its_position() {
    assert_eq!(fixture_login_password(1), FIXTURE_FIRST_PASSWORD);
    assert_eq!(fixture_login_password(42), "Fictional-Pass-0042");
}
