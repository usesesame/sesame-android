use super::*;
use crate::fixtures::{
    ALL_KINDS_CARD_ID, ALL_KINDS_CUSTOM_RECORD_ID, ALL_KINDS_DOCUMENT_ID, ALL_KINDS_LICENSE_ID,
    ALL_KINDS_LOCKED_SECURE_NOTE_ID, ALL_KINDS_LOGIN_ID, ALL_KINDS_SECURE_NOTE_ID,
    ALL_KINDS_SSH_KEY_ID, ALL_KINDS_WIFI_ID, DETAIL_GAP_CARD_ID, DETAIL_PLAIN_LOGIN_ID,
    DETAIL_TRASHED_LOGIN_ID, FIXTURE_PASSWORD, NEEDLE_CARD_LEGACY_FIELD, NEEDLE_CARD_NUMBER,
    NEEDLE_CARD_SECURITY_CODE, NEEDLE_CUSTOM_SECRET_FIELD_VALUE, NEEDLE_DOCUMENT_NUMBER,
    NEEDLE_LICENSE_KEY, NEEDLE_LOCKED_SECURE_NOTE_CONTENT, NEEDLE_LOGIN_BACKUP_CODE,
    NEEDLE_LOGIN_LEGACY_FIELD, NEEDLE_LOGIN_PASSWORD, NEEDLE_SECOND_BACKUP_CODE,
    NEEDLE_SECURE_NOTE_LEGACY_FIELD, NEEDLE_SSH_PASSPHRASE, NEEDLE_SSH_PRIVATE_KEY,
    NEEDLE_WIFI_PASSWORD,
};
use crate::test_support::{unlocked_details_core, write_details, TestDir};
use sesame_core::storage::commit_payload_change;

const WRONG_PASSWORD: &[u8] = b"fictional-wrong-passphrase-51";

fn after(base: Instant, seconds: u64) -> Instant {
    base + Duration::from_secs(seconds)
}

fn reveal_text(
    core: &mut SessionCore,
    now: Instant,
    id: &str,
    kind: ItemKind,
    key: &str,
) -> Result<String, MobileError> {
    core.reveal_field(now, id, kind, key)
        .map(|bytes| String::from_utf8(bytes).expect("text"))
}

fn open_core(directory: &TestDir, base: Instant) -> SessionCore {
    unlocked_details_core(directory, base)
}

fn refused_with(result: Result<Vec<u8>, MobileError>) -> Option<&'static str> {
    match result {
        Ok(_) => None,
        Err(MobileError::PresenceRequired) => Some("required"),
        Err(MobileError::PresenceCooldown) => Some("cooldown"),
        Err(MobileError::PasswordIncorrect) => Some("incorrect"),
        Err(MobileError::WrongKind) => Some("kind"),
        Err(MobileError::UnknownSlot) => Some("slot"),
        Err(MobileError::EmptySlot) => Some("empty"),
        Err(MobileError::ItemNotFound) => Some("missing"),
        Err(MobileError::Locked) => Some("locked"),
        Err(_) => Some("other"),
    }
}

fn grant_refusal(result: Result<(), MobileError>) -> Option<&'static str> {
    refused_with(result.map(|()| Vec::new()))
}

fn read_card(core: &mut SessionCore, now: Instant) -> Option<&'static str> {
    refused_with(core.reveal_field(now, ALL_KINDS_CARD_ID, ItemKind::Card, "number"))
}

fn presence_refusal(core: &SessionCore, now: Instant) -> Option<&'static str> {
    grant_refusal(core.require_presence(now))
}

#[test]
fn every_secret_slot_of_every_kind_reveals_its_stored_value() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    let joined_codes = format!("{NEEDLE_LOGIN_BACKUP_CODE}\n{NEEDLE_SECOND_BACKUP_CODE}");
    let table = [
        (
            ALL_KINDS_LOGIN_ID,
            ItemKind::Login,
            "password",
            NEEDLE_LOGIN_PASSWORD,
        ),
        (
            ALL_KINDS_LOGIN_ID,
            ItemKind::Login,
            "backupCodes",
            joined_codes.as_str(),
        ),
        (
            ALL_KINDS_LOGIN_ID,
            ItemKind::Login,
            "field:0",
            NEEDLE_LOGIN_LEGACY_FIELD,
        ),
        (
            ALL_KINDS_CARD_ID,
            ItemKind::Card,
            "number",
            NEEDLE_CARD_NUMBER,
        ),
        (
            ALL_KINDS_CARD_ID,
            ItemKind::Card,
            "securityCode",
            NEEDLE_CARD_SECURITY_CODE,
        ),
        (
            ALL_KINDS_CARD_ID,
            ItemKind::Card,
            "legacy:0",
            NEEDLE_CARD_LEGACY_FIELD,
        ),
        (
            ALL_KINDS_WIFI_ID,
            ItemKind::WifiNetwork,
            "password",
            NEEDLE_WIFI_PASSWORD,
        ),
        (
            ALL_KINDS_SSH_KEY_ID,
            ItemKind::SshKey,
            "privateKey",
            NEEDLE_SSH_PRIVATE_KEY,
        ),
        (
            ALL_KINDS_SSH_KEY_ID,
            ItemKind::SshKey,
            "passphrase",
            NEEDLE_SSH_PASSPHRASE,
        ),
        (
            ALL_KINDS_LICENSE_ID,
            ItemKind::SoftwareLicense,
            "licenseKey",
            NEEDLE_LICENSE_KEY,
        ),
        (
            ALL_KINDS_DOCUMENT_ID,
            ItemKind::Document,
            "documentNumber",
            NEEDLE_DOCUMENT_NUMBER,
        ),
        (
            ALL_KINDS_CUSTOM_RECORD_ID,
            ItemKind::CustomRecord,
            "field:1",
            NEEDLE_CUSTOM_SECRET_FIELD_VALUE,
        ),
        (
            ALL_KINDS_LOCKED_SECURE_NOTE_ID,
            ItemKind::SecureNote,
            "content",
            NEEDLE_LOCKED_SECURE_NOTE_CONTENT,
        ),
        (
            ALL_KINDS_SECURE_NOTE_ID,
            ItemKind::SecureNote,
            "legacy:0",
            NEEDLE_SECURE_NOTE_LEGACY_FIELD,
        ),
    ];
    for (id, kind, key, expected) in table {
        assert_eq!(
            reveal_text(&mut core, base, id, kind, key).as_deref().ok(),
            Some(expected),
            "{id} {key}"
        );
    }
}

#[test]
fn secrets_are_read_without_another_password_until_the_vault_locks() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    for second in [0, 120, 5_000] {
        assert_eq!(read_card(&mut core, after(base, second)), None, "{second}");
    }
    core.lock();
    assert_eq!(read_card(&mut core, after(base, 5_001)), Some("locked"));
}

#[test]
fn the_sixteenth_read_in_a_minute_needs_the_password_and_waiting_does_not_help() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    for second in 0..15 {
        assert_eq!(read_card(&mut core, after(base, second)), None, "{second}");
    }
    assert_eq!(read_card(&mut core, after(base, 15)), Some("required"));
    assert_eq!(presence_refusal(&core, after(base, 15)), Some("required"));
    assert_eq!(read_card(&mut core, after(base, 5_000)), Some("required"));
    core.grant_presence(after(base, 5_000), FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    for _ in 0..15 {
        assert_eq!(read_card(&mut core, after(base, 5_000)), None);
    }
    assert_eq!(read_card(&mut core, after(base, 5_000)), Some("required"));
}

#[test]
fn slow_reading_stops_after_forty_in_fifteen_minutes() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    for read in 0..40 {
        assert_eq!(read_card(&mut core, after(base, read * 20)), None, "{read}");
    }
    assert_eq!(read_card(&mut core, after(base, 800)), Some("required"));
}

#[test]
fn reads_older_than_fifteen_minutes_no_longer_count() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    for read in 0..80 {
        assert_eq!(read_card(&mut core, after(base, read * 30)), None, "{read}");
    }
}

#[test]
fn changing_or_using_items_does_not_reset_the_read_count() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    for _ in 0..15 {
        assert_eq!(read_card(&mut core, base), None);
        core.record_item_use(ALL_KINDS_LOGIN_ID).expect("recorded");
    }
    assert_eq!(read_card(&mut core, base), Some("required"));
}

#[test]
fn a_correct_password_grants_120_seconds_from_the_moment_it_was_checked() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    let late = after(base, 1_000);
    assert!(core.require_presence(late).is_err());
    core.grant_presence(late, FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    for second in [0, 60, 119] {
        assert!(core.require_presence(after(late, second)).is_ok());
    }
    assert_eq!(presence_refusal(&core, after(late, 120)), Some("required"));
}

#[test]
fn lock_ends_the_grant_and_every_call() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.lock();
    assert_eq!(
        refused_with(core.reveal_field(base, ALL_KINDS_CARD_ID, ItemKind::Card, "number")),
        Some("locked")
    );
    assert_eq!(
        grant_refusal(core.grant_presence(base, FIXTURE_PASSWORD.as_bytes())),
        Some("locked")
    );
    assert!(core.presence.require(base, core.epoch).is_err());
}

#[test]
fn an_epoch_advance_ends_the_grant_and_a_later_grant_covers_the_new_epoch() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    assert!(core.require_presence(base).is_ok());
    core.advance_epoch();
    assert_eq!(presence_refusal(&core, after(base, 1)), Some("required"));
    core.grant_presence(after(base, 2), FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    assert!(core.require_presence(after(base, 3)).is_ok());
}

#[test]
fn a_grant_from_an_older_epoch_is_refused_even_if_it_was_not_revoked() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.epoch = core.epoch.wrapping_add(1);
    assert_eq!(presence_refusal(&core, base), Some("required"));
}

#[test]
fn the_refusals_are_distinct() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    let mut now = base;
    let mut refusal = |id: &str, kind: ItemKind, key: &str| {
        now += Duration::from_secs(30);
        refused_with(core.reveal_field(now, id, kind, key))
    };
    assert_eq!(
        refusal(ALL_KINDS_CARD_ID, ItemKind::WifiNetwork, "number"),
        Some("kind")
    );
    assert_eq!(
        refusal(ALL_KINDS_LOGIN_ID, ItemKind::Card, "password"),
        Some("kind")
    );
    assert_eq!(
        refusal(ALL_KINDS_CARD_ID, ItemKind::Card, "nonsense"),
        Some("slot")
    );
    assert_eq!(refusal(ALL_KINDS_CARD_ID, ItemKind::Card, ""), Some("slot"));
    assert_eq!(
        refusal(ALL_KINDS_CARD_ID, ItemKind::Card, "cardholderName"),
        Some("slot")
    );
    assert_eq!(
        refusal(ALL_KINDS_CARD_ID, ItemKind::Card, " number"),
        Some("slot")
    );
    assert_eq!(
        refusal(ALL_KINDS_CARD_ID, ItemKind::Card, "legacy:7"),
        Some("slot")
    );
    assert_eq!(
        refusal(ALL_KINDS_LOGIN_ID, ItemKind::Login, "number"),
        Some("slot")
    );
    assert_eq!(
        refusal(ALL_KINDS_SECURE_NOTE_ID, ItemKind::SecureNote, "content"),
        Some("slot")
    );
    assert_eq!(
        refusal(
            ALL_KINDS_CUSTOM_RECORD_ID,
            ItemKind::CustomRecord,
            "field:0"
        ),
        Some("slot")
    );
    assert_eq!(
        refusal(
            ALL_KINDS_CUSTOM_RECORD_ID,
            ItemKind::CustomRecord,
            "field:9"
        ),
        Some("slot")
    );
    assert_eq!(
        refusal(DETAIL_GAP_CARD_ID, ItemKind::Card, "securityCode"),
        Some("empty")
    );
    assert_eq!(
        refusal(DETAIL_PLAIN_LOGIN_ID, ItemKind::Login, "password"),
        Some("empty")
    );
    assert_eq!(
        refusal(DETAIL_PLAIN_LOGIN_ID, ItemKind::Login, "backupCodes"),
        Some("empty")
    );
    assert_eq!(
        refusal(DETAIL_TRASHED_LOGIN_ID, ItemKind::Login, "password"),
        Some("missing")
    );
    assert_eq!(
        refusal("missing", ItemKind::Login, "password"),
        Some("missing")
    );
    assert_eq!(refusal("", ItemKind::Login, "password"), Some("missing"));
    assert_eq!(refusal(DETAIL_GAP_CARD_ID, ItemKind::Card, "number"), None);
}

#[test]
fn an_exhausted_read_count_refuses_before_it_says_whether_an_item_or_slot_exists() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    while read_card(&mut core, base).is_none() {}
    for (id, kind, key) in [
        (ALL_KINDS_CARD_ID, ItemKind::Card, "number"),
        (ALL_KINDS_CARD_ID, ItemKind::WifiNetwork, "number"),
        (ALL_KINDS_CARD_ID, ItemKind::Card, "nonsense"),
        (DETAIL_GAP_CARD_ID, ItemKind::Card, "securityCode"),
        (DETAIL_TRASHED_LOGIN_ID, ItemKind::Login, "password"),
        ("missing", ItemKind::Login, "password"),
    ] {
        assert_eq!(
            refused_with(core.reveal_field(base, id, kind, key)),
            Some("required"),
            "{id} {key}"
        );
    }
}

#[test]
fn an_item_deleted_while_the_grant_is_live_can_no_longer_be_revealed() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    assert!(core
        .reveal_field(base, ALL_KINDS_LOGIN_ID, ItemKind::Login, "password")
        .is_ok());
    let vault = core.vault.as_mut().expect("unlocked vault");
    let mut payload = (*vault.open_payload().expect("payload")).clone();
    payload
        .entries
        .retain(|entry| entry.id != ALL_KINDS_LOGIN_ID);
    commit_payload_change(vault, payload).expect("committed payload");
    assert_eq!(
        refused_with(core.reveal_field(base, ALL_KINDS_LOGIN_ID, ItemKind::Login, "password")),
        Some("missing")
    );
}

#[test]
fn a_wrong_password_grants_nothing() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    assert_eq!(
        grant_refusal(core.grant_presence(base, WRONG_PASSWORD)),
        Some("incorrect")
    );
    assert_eq!(presence_refusal(&core, base), Some("required"));
}

#[test]
fn passwords_that_cannot_be_checked_count_as_failures_and_grant_nothing() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    let mut not_utf8 = FIXTURE_PASSWORD.as_bytes().to_vec();
    not_utf8.push(0xff);
    let oversized = vec![b'a'; 5_000];
    for bad in [Vec::new(), not_utf8, oversized] {
        assert_eq!(
            grant_refusal(core.grant_presence(base, &bad)),
            Some("other")
        );
    }
    assert_eq!(
        grant_refusal(core.grant_presence(base, FIXTURE_PASSWORD.as_bytes())),
        Some("cooldown")
    );
}

#[test]
fn three_failures_start_a_cooldown_that_refuses_even_the_right_password() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    for _ in 0..2 {
        assert_eq!(
            grant_refusal(core.grant_presence(base, WRONG_PASSWORD)),
            Some("incorrect")
        );
    }
    assert_eq!(
        grant_refusal(core.grant_presence(base, WRONG_PASSWORD)),
        Some("incorrect")
    );
    assert_eq!(
        grant_refusal(core.grant_presence(after(base, 4), FIXTURE_PASSWORD.as_bytes())),
        Some("cooldown")
    );
    assert_eq!(presence_refusal(&core, after(base, 4)), Some("cooldown"));
    assert!(core
        .grant_presence(after(base, 5), FIXTURE_PASSWORD.as_bytes())
        .is_ok());
}

#[test]
fn attempts_during_a_cooldown_are_refused_without_extending_it() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    for _ in 0..3 {
        let _ = core.grant_presence(base, WRONG_PASSWORD);
    }
    for second in 1..5 {
        assert_eq!(
            grant_refusal(core.grant_presence(after(base, second), WRONG_PASSWORD)),
            Some("cooldown")
        );
    }
    assert_eq!(
        grant_refusal(core.grant_presence(after(base, 5), WRONG_PASSWORD)),
        Some("incorrect")
    );
    assert_eq!(
        grant_refusal(core.grant_presence(after(base, 14), FIXTURE_PASSWORD.as_bytes())),
        Some("cooldown")
    );
    assert!(core
        .grant_presence(after(base, 15), FIXTURE_PASSWORD.as_bytes())
        .is_ok());
}

#[test]
fn the_cooldown_follows_5_10_20_up_to_300_seconds_and_persists_until_a_success() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    let mut now = base;
    let mut failures = 0;
    for wait in [5_u64, 10, 20, 40, 80, 160, 300, 300] {
        while failures < 2 {
            let _ = core.grant_presence(now, WRONG_PASSWORD);
            failures += 1;
        }
        assert_eq!(
            grant_refusal(core.grant_presence(now, WRONG_PASSWORD)),
            Some("incorrect")
        );
        failures += 1;
        let almost = now + Duration::from_millis(wait * 1_000 - 1);
        assert_eq!(
            grant_refusal(core.grant_presence(almost, FIXTURE_PASSWORD.as_bytes())),
            Some("cooldown"),
            "{wait}"
        );
        now += Duration::from_secs(wait);
    }
    assert!(core
        .grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .is_ok());
    assert!(core.require_presence(now).is_ok());
}

#[test]
fn a_success_resets_the_cooldown_progress() {
    let directory = TestDir::new();
    let base = Instant::now();
    let mut core = open_core(&directory, base);
    core.advance_epoch();
    let mut now = base;
    for _ in 0..4 {
        let _ = core.grant_presence(now, WRONG_PASSWORD);
        now += Duration::from_secs(400);
    }
    core.grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    for _ in 0..2 {
        assert_eq!(
            grant_refusal(core.grant_presence(now, WRONG_PASSWORD)),
            Some("incorrect")
        );
    }
    assert!(core
        .grant_presence(now, FIXTURE_PASSWORD.as_bytes())
        .is_ok());
    assert_eq!(
        grant_refusal(core.grant_presence(now, WRONG_PASSWORD)),
        Some("incorrect")
    );
}

#[test]
fn the_unlock_grant_is_bound_to_the_first_epoch() {
    let directory = TestDir::new();
    let path = write_details(&directory);
    let base = Instant::now();
    let core = SessionCore::open_at(base, &path, FIXTURE_PASSWORD.as_bytes()).expect("opened");
    assert!(core.presence.require(base, FIRST_EPOCH).is_ok());
    assert!(core.presence.require(base, FIRST_EPOCH + 1).is_err());
    assert!(SessionCore::open_at(base, &path, WRONG_PASSWORD).is_err());
}
