use crate::error::MobileError;
use crate::test_support::TestDir;
use crate::write_support::*;

#[test]
fn recording_use_sets_the_last_used_time_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_eq!(stored_login(&core, LOGIN_ID).last_used_at, Some(OLD_USED));
    core.record_item_use(LOGIN_ID).expect("recorded");
    let recorded = stored_login(&core, LOGIN_ID).last_used_at.expect("used");
    assert!(recorded > OLD_USED);
    let summary = core
        .items(None)
        .expect("items")
        .into_iter()
        .find(|item| item.id == LOGIN_ID)
        .expect("login");
    assert_eq!(summary.last_used_at, Some(recorded));
    let again = reopened(&directory);
    assert_eq!(stored_login(&again, LOGIN_ID).last_used_at, Some(recorded));
}

#[test]
fn recording_use_advances_the_session_epoch() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let epoch = core.epoch();
    core.record_item_use(LOGIN_ID).expect("recorded");
    assert_eq!(core.epoch(), epoch + 1);
}

#[test]
fn recording_use_after_lock_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.lock();
    assert_eq!(
        core.record_item_use(LOGIN_ID).expect_err("locked"),
        MobileError::Locked
    );
}

#[test]
fn recording_use_for_a_missing_item_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_eq!(
        core.record_item_use("missing").expect_err("missing"),
        MobileError::ItemNotFound
    );
}
