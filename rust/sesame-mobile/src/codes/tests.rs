use std::time::Instant;

use super::*;
use crate::fixtures::{
    ALL_KINDS_CARD_ID, ALL_KINDS_LOGIN_ID, DETAIL_PLAIN_LOGIN_ID, DETAIL_SECOND_TOTP_LOGIN_ID,
    DETAIL_TRASHED_LOGIN_ID, DETAIL_UNUSABLE_TOTP_LOGIN_ID, NEEDLE_LOGIN_TOTP_SEED,
    NEEDLE_SECOND_TOTP_SEED, NEEDLE_UNUSABLE_TOTP_SEED, SLOT_NEEDLES,
};
use crate::test_support::{unlocked_details_core, TestDir};
use sesame_core::snapshot::current_totp;

fn expected_around(seed: &str, observed: &CurrentCode, before: &(String, u64, u64)) {
    let after = current_totp(seed).expect("usable seed");
    assert!(
        observed.code == before.0 || observed.code == after.0,
        "the code does not match the seed"
    );
    assert_eq!(observed.period, 30);
    assert!((1..=30).contains(&observed.seconds_left));
    assert_eq!(observed.code.len(), 6);
    assert!(observed.code.chars().all(|digit| digit.is_ascii_digit()));
}

#[test]
fn codes_lists_only_logins_with_a_usable_seed_in_title_order() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    let listed = core.codes().expect("codes");
    let summary: Vec<(&str, &str, &str)> = listed
        .iter()
        .map(|code| {
            (
                code.id.as_str(),
                code.title.as_str(),
                code.subtitle.as_str(),
            )
        })
        .collect();
    assert_eq!(
        summary,
        vec![
            (DETAIL_SECOND_TOTP_LOGIN_ID, "Anchor Bank", "anchor.otter"),
            (ALL_KINDS_LOGIN_ID, "Harbor Mail", "river.otter"),
        ]
    );
}

#[test]
fn neither_call_returns_the_seed_in_any_field() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    let mut text = format!("{:?}", core.codes().expect("codes"));
    for id in [ALL_KINDS_LOGIN_ID, DETAIL_SECOND_TOTP_LOGIN_ID] {
        text.push_str(&format!("{:?}", core.current_code(id).expect("code")));
    }
    let text = text.to_lowercase();
    for needle in SLOT_NEEDLES {
        assert!(!text.contains(&needle.to_lowercase()), "leaked {needle}");
    }
}

#[test]
fn current_code_matches_the_cores_code_for_the_stored_seed() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    for (id, seed) in [
        (ALL_KINDS_LOGIN_ID, NEEDLE_LOGIN_TOTP_SEED),
        (DETAIL_SECOND_TOTP_LOGIN_ID, NEEDLE_SECOND_TOTP_SEED),
    ] {
        let before = current_totp(seed).expect("usable seed");
        let observed = core.current_code(id).expect("code");
        expected_around(seed, &observed, &before);
    }
}

#[test]
fn different_seeds_give_different_codes_and_a_code_needs_no_grant() {
    let directory = TestDir::new();
    let mut core = unlocked_details_core(&directory, Instant::now());
    core.advance_epoch();
    let first = core.current_code(ALL_KINDS_LOGIN_ID).expect("first");
    let second = core
        .current_code(DETAIL_SECOND_TOTP_LOGIN_ID)
        .expect("second");
    assert_ne!(first.code, second.code);
}

#[test]
fn a_login_without_a_seed_has_no_code() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    assert!(matches!(
        core.current_code(DETAIL_PLAIN_LOGIN_ID),
        Err(MobileError::CodeUnavailable)
    ));
}

#[test]
fn a_seed_the_core_cannot_use_has_no_code_and_is_not_listed() {
    assert!(current_totp(NEEDLE_UNUSABLE_TOTP_SEED).is_none());
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    assert!(matches!(
        core.current_code(DETAIL_UNUSABLE_TOTP_LOGIN_ID),
        Err(MobileError::CodeUnavailable)
    ));
    assert!(core
        .codes()
        .expect("codes")
        .iter()
        .all(|code| code.id != DETAIL_UNUSABLE_TOTP_LOGIN_ID));
}

#[test]
fn a_deleted_unknown_or_non_login_item_is_not_found() {
    let directory = TestDir::new();
    let core = unlocked_details_core(&directory, Instant::now());
    for id in [DETAIL_TRASHED_LOGIN_ID, "missing", ALL_KINDS_CARD_ID, ""] {
        assert!(
            matches!(core.current_code(id), Err(MobileError::ItemNotFound)),
            "{id}"
        );
    }
}

#[test]
fn a_locked_session_lists_and_computes_nothing() {
    let directory = TestDir::new();
    let mut core = unlocked_details_core(&directory, Instant::now());
    core.lock();
    assert!(matches!(core.codes(), Err(MobileError::Locked)));
    assert!(matches!(
        core.current_code(ALL_KINDS_LOGIN_ID),
        Err(MobileError::Locked)
    ));
}
