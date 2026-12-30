use super::*;
use crate::fixtures::{
    fixture_login_id, fixture_login_password, FIXTURE_FIRST_PASSWORD, FIXTURE_FIRST_URL,
    FIXTURE_FIRST_USERNAME, FIXTURE_PASSWORD, FIXTURE_VAULT_NAME,
};
use crate::fixtures::{
    EXCLUDED_NEEDLES, NEEDLE_CARD_EXPIRY_MONTH, NEEDLE_CARD_EXPIRY_YEAR, NEEDLE_CARD_LEGACY_FIELD,
    NEEDLE_CARD_NOTES, NEEDLE_CARD_NUMBER, NEEDLE_CARD_SECURITY_CODE, NEEDLE_CUSTOM_FIELD_KIND,
    NEEDLE_CUSTOM_FIELD_VALUE, NEEDLE_CUSTOM_NOTES, NEEDLE_CUSTOM_SECRET_FIELD_VALUE,
    NEEDLE_DOCUMENT_ATTACHMENT_NAME, NEEDLE_DOCUMENT_EXPIRY_DATE, NEEDLE_DOCUMENT_ISSUE_DATE,
    NEEDLE_DOCUMENT_NOTES, NEEDLE_DOCUMENT_NUMBER, NEEDLE_IDENTITY_ADDRESS_LINE1,
    NEEDLE_IDENTITY_ADDRESS_LINE2, NEEDLE_IDENTITY_LEGACY_FIELD, NEEDLE_IDENTITY_POSTAL_CODE,
    NEEDLE_IDENTITY_REGION, NEEDLE_LICENSE_KEY, NEEDLE_LICENSE_NOTES, NEEDLE_LICENSE_PURCHASE_DATE,
    NEEDLE_LOCKED_SECURE_NOTE_CONTENT, NEEDLE_LOGIN_BACKUP_CODE, NEEDLE_LOGIN_EXTRA_URL,
    NEEDLE_LOGIN_IMPORT_SOURCE, NEEDLE_LOGIN_LEGACY_FIELD, NEEDLE_LOGIN_NOTES,
    NEEDLE_LOGIN_PASSWORD, NEEDLE_LOGIN_RECOVERY_EMAIL, NEEDLE_LOGIN_RECOVERY_PHONE,
    NEEDLE_LOGIN_TOTP, NEEDLE_LOGIN_URL_PATH, NEEDLE_SECURE_NOTE_CONTENT,
    NEEDLE_SECURE_NOTE_LEGACY_FIELD, NEEDLE_SSH_NOTES, NEEDLE_SSH_PASSPHRASE,
    NEEDLE_SSH_PRIVATE_KEY, NEEDLE_SSH_PUBLIC_KEY, NEEDLE_WIFI_NOTES, NEEDLE_WIFI_PASSWORD,
    NEEDLE_WIFI_SECURITY_TYPE,
};
use crate::origin::MAX_MATCHING_LOGINS;
use crate::test_support::{
    digest, fixture_bytes, target, unlocked_all_kinds_core, unlocked_core, write_all_kinds,
    write_fixture, TestDir,
};
use sesame_core::storage::{commit_payload_change, payload_with_saved_login};
use sesame_core::types::{LegacyField, MatchRule, SecureNote, VaultEntry, VaultPayload};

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
fn a_wrong_password_a_damaged_file_and_a_missing_file_fail_differently() {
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
    assert!(matches!(result, Err(MobileError::VaultDamaged)));

    let missing = directory.path("missing.sesame");
    let result = VaultSession::unlock(
        missing.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    );
    assert!(matches!(result, Err(MobileError::VaultUnreadable)));

    let garbage = directory.path("garbage.sesame");
    std::fs::write(&garbage, b"not a vault").expect("garbage file");
    let result = VaultSession::unlock(
        garbage.to_string_lossy().into_owned(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    );
    assert!(matches!(result, Err(MobileError::VaultDamaged)));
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

fn planted_strings(item: &TaggedItem) -> Vec<String> {
    let legacy = |fields: &[LegacyField]| -> Vec<String> {
        fields
            .iter()
            .flat_map(|field| [field.label.clone(), field.value.clone()])
            .collect()
    };
    match item {
        TaggedItem::Login(entry) => {
            let mut strings = vec![
                entry.password.clone(),
                entry.url.clone(),
                entry.notes.clone().unwrap_or_default(),
                entry.totp.clone().unwrap_or_default(),
                entry.recovery_email.clone().unwrap_or_default(),
                entry.recovery_phone.clone().unwrap_or_default(),
                entry.import_source.clone().unwrap_or_default(),
            ];
            strings.extend(entry.urls.clone());
            strings.extend(entry.backup_codes.clone());
            strings.extend(legacy(&entry.legacy_fields));
            strings.extend(
                entry
                    .custom_fields
                    .iter()
                    .flat_map(|field| [field.label.clone(), field.value.clone()]),
            );
            strings
        }
        TaggedItem::Identity(identity) => {
            let mut strings = vec![
                identity.address_line1.clone(),
                identity.address_line2.clone(),
                identity.region.clone(),
                identity.postal_code.clone(),
            ];
            strings.extend(legacy(&identity.legacy_fields));
            strings
        }
        TaggedItem::SecureNote(note) => {
            let mut strings = vec![note.content.clone()];
            strings.extend(legacy(&note.legacy_fields));
            strings
        }
        TaggedItem::Card(card) => {
            let mut strings = vec![
                card.number.clone(),
                card.security_code.clone(),
                card.notes.clone(),
                card.expiry_month.clone(),
                card.expiry_year.clone(),
            ];
            strings.extend(legacy(&card.legacy_fields));
            strings
        }
        TaggedItem::WifiNetwork(network) => vec![
            network.password.clone(),
            network.notes.clone(),
            network.security_type.clone(),
        ],
        TaggedItem::SshKey(key) => vec![
            key.private_key.clone(),
            key.public_key.clone(),
            key.passphrase.clone(),
            key.notes.clone(),
        ],
        TaggedItem::SoftwareLicense(license) => vec![
            license.license_key.clone(),
            license.notes.clone(),
            license.purchase_date.clone(),
        ],
        TaggedItem::Document(document) => {
            let mut strings = vec![
                document.document_number.clone(),
                document.notes.clone(),
                document.issue_date.clone(),
                document.expiry_date.clone(),
            ];
            strings.extend(
                document
                    .attachments
                    .iter()
                    .map(|attachment| attachment.filename.clone()),
            );
            strings
        }
        TaggedItem::CustomRecord(record) => {
            let mut strings = vec![record.notes.clone()];
            for field in &record.fields {
                strings.push(field.value.clone());
                strings.push(field.kind.clone());
            }
            strings
        }
    }
}

fn assert_needle_is_planted_once(core: &SessionCore, needle: &str) {
    let vault = core.vault.as_ref().expect("unlocked vault");
    let payload = vault.open_payload().expect("payload");
    let holders = payload
        .item_views()
        .iter()
        .flat_map(planted_strings)
        .filter(|text| text.contains(needle))
        .count();
    assert_eq!(
        holders, 1,
        "{needle} must sit in exactly one excluded field"
    );
}

fn assert_no_needle_in_summaries(core: &SessionCore) {
    let mut everything = format!("{:?}", core.items(None).expect("items"));
    everything.push_str(&format!("{:?}", core.home().expect("home")));
    everything.push_str(&format!(
        "{:?}",
        core.search("harbor travel passport", None, 500)
            .expect("search")
    ));
    for needle in EXCLUDED_NEEDLES {
        assert!(!everything.contains(needle), "{needle} reached a summary");
    }
}

fn assert_needle_is_excluded(needle: &str) {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    assert_needle_is_planted_once(&core, needle);
    let half = &needle[..needle.len() / 2];
    let mut mistyped = needle.to_string();
    mistyped.replace_range(needle.len() - 3..needle.len() - 2, "x");
    let queries = [
        needle.to_string(),
        needle.to_uppercase(),
        half.to_string(),
        needle[..needle.len() - 1].to_string(),
        mistyped,
        format!("harbor {needle}"),
        format!("{needle} {needle}"),
    ];
    for query in queries {
        for kind in [None, Some(ItemKind::Login), Some(ItemKind::Document)] {
            let results = core.search(&query, kind, 500).expect("search");
            assert!(results.is_empty(), "{query} matched {results:?}");
        }
    }
    assert_no_needle_in_summaries(&core);
}

macro_rules! excluded_field_tests {
    ($($name:ident => $needle:ident),* $(,)?) => {
        $(
            #[test]
            fn $name() {
                assert_needle_is_excluded($needle);
            }
        )*
    };
}

excluded_field_tests! {
    login_notes_never_matches => NEEDLE_LOGIN_NOTES,
    login_password_never_matches => NEEDLE_LOGIN_PASSWORD,
    login_totp_never_matches => NEEDLE_LOGIN_TOTP,
    login_backup_code_never_matches => NEEDLE_LOGIN_BACKUP_CODE,
    login_recovery_email_never_matches => NEEDLE_LOGIN_RECOVERY_EMAIL,
    login_recovery_phone_never_matches => NEEDLE_LOGIN_RECOVERY_PHONE,
    login_extra_url_never_matches => NEEDLE_LOGIN_EXTRA_URL,
    login_url_path_never_matches => NEEDLE_LOGIN_URL_PATH,
    login_import_source_never_matches => NEEDLE_LOGIN_IMPORT_SOURCE,
    login_legacy_field_never_matches => NEEDLE_LOGIN_LEGACY_FIELD,
    identity_address_line1_never_matches => NEEDLE_IDENTITY_ADDRESS_LINE1,
    identity_address_line2_never_matches => NEEDLE_IDENTITY_ADDRESS_LINE2,
    identity_region_never_matches => NEEDLE_IDENTITY_REGION,
    identity_postal_code_never_matches => NEEDLE_IDENTITY_POSTAL_CODE,
    identity_legacy_field_never_matches => NEEDLE_IDENTITY_LEGACY_FIELD,
    secure_note_content_never_matches => NEEDLE_SECURE_NOTE_CONTENT,
    locked_secure_note_content_never_matches => NEEDLE_LOCKED_SECURE_NOTE_CONTENT,
    secure_note_legacy_field_never_matches => NEEDLE_SECURE_NOTE_LEGACY_FIELD,
    card_number_never_matches => NEEDLE_CARD_NUMBER,
    card_security_code_never_matches => NEEDLE_CARD_SECURITY_CODE,
    card_notes_never_matches => NEEDLE_CARD_NOTES,
    card_expiry_month_never_matches => NEEDLE_CARD_EXPIRY_MONTH,
    card_expiry_year_never_matches => NEEDLE_CARD_EXPIRY_YEAR,
    card_legacy_field_never_matches => NEEDLE_CARD_LEGACY_FIELD,
    wifi_password_never_matches => NEEDLE_WIFI_PASSWORD,
    wifi_notes_never_matches => NEEDLE_WIFI_NOTES,
    wifi_security_type_never_matches => NEEDLE_WIFI_SECURITY_TYPE,
    ssh_private_key_never_matches => NEEDLE_SSH_PRIVATE_KEY,
    ssh_public_key_never_matches => NEEDLE_SSH_PUBLIC_KEY,
    ssh_passphrase_never_matches => NEEDLE_SSH_PASSPHRASE,
    ssh_notes_never_matches => NEEDLE_SSH_NOTES,
    license_key_never_matches => NEEDLE_LICENSE_KEY,
    license_notes_never_matches => NEEDLE_LICENSE_NOTES,
    license_purchase_date_never_matches => NEEDLE_LICENSE_PURCHASE_DATE,
    document_number_never_matches => NEEDLE_DOCUMENT_NUMBER,
    document_notes_never_matches => NEEDLE_DOCUMENT_NOTES,
    document_issue_date_never_matches => NEEDLE_DOCUMENT_ISSUE_DATE,
    document_expiry_date_never_matches => NEEDLE_DOCUMENT_EXPIRY_DATE,
    document_attachment_name_never_matches => NEEDLE_DOCUMENT_ATTACHMENT_NAME,
    custom_field_value_never_matches => NEEDLE_CUSTOM_FIELD_VALUE,
    custom_secret_field_value_never_matches => NEEDLE_CUSTOM_SECRET_FIELD_VALUE,
    custom_field_kind_never_matches => NEEDLE_CUSTOM_FIELD_KIND,
    custom_notes_never_matches => NEEDLE_CUSTOM_NOTES,
}

fn ids(results: Vec<ItemSummary>) -> Vec<String> {
    results.into_iter().map(|summary| summary.id).collect()
}

fn row(id: &str, kind: ItemKind, title: &str) -> (String, ItemKind, String) {
    (id.to_string(), kind, title.to_string())
}

fn compact(results: Vec<ItemSummary>) -> Vec<(String, ItemKind, String)> {
    results
        .into_iter()
        .map(|summary| (summary.id, summary.kind, summary.title))
        .collect()
}

#[test]
fn an_unlocked_session_searches_the_allowed_fields_of_every_kind() {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    let expect = |query: &str, expected: Vec<(String, ItemKind, String)>| {
        assert_eq!(
            compact(core.search(query, None, 500).expect("search")),
            expected,
            "{query}"
        );
    };
    expect(
        "otter",
        vec![row("kind-login", ItemKind::Login, "Harbor Mail")],
    );
    expect(
        "mail.example.test",
        vec![row("kind-login", ItemKind::Login, "Harbor Mail")],
    );
    expect(
        "daily",
        vec![row("kind-login", ItemKind::Login, "Harbor Mail")],
    );
    expect(
        "kaunas",
        vec![row("kind-identity", ItemKind::Identity, "Passport Profile")],
    );
    expect(
        "lantern",
        vec![row("kind-wifi", ItemKind::WifiNetwork, "Home Router")],
    );
    expect(
        "ed25519",
        vec![row("kind-ssh-key", ItemKind::SshKey, "Build Server")],
    );
    expect(
        "brightmarket",
        vec![row(
            "kind-license",
            ItemKind::SoftwareLicense,
            "Editor Licence",
        )],
    );
    expect(
        "migration",
        vec![row("kind-document", ItemKind::Document, "Residence Permit")],
    );
    expect(
        "spare",
        vec![row(
            "kind-custom-record",
            ItemKind::CustomRecord,
            "Locker Combination",
        )],
    );
    expect(
        "fennick",
        vec![
            row("kind-identity", ItemKind::Identity, "Passport Profile"),
            row("kind-card", ItemKind::Card, "Travel Card"),
        ],
    );
    expect(
        "travel",
        vec![
            row("kind-card", ItemKind::Card, "Travel Card"),
            row("kind-login", ItemKind::Login, "Harbor Mail"),
        ],
    );
    expect("inbox", Vec::new());
    expect("www", Vec::new());
    expect("secure", Vec::new());
}

#[test]
fn the_session_search_skips_a_locked_secure_note_body_and_an_open_one() {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    for query in ["garden plans", "cellar inventory"] {
        assert_eq!(core.search(query, None, 500).expect("search").len(), 1);
    }
}

#[test]
fn the_session_lists_home_from_the_unlocked_vault() {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    let home = core.home().expect("home");
    assert_eq!(
        compact(home.favourites),
        vec![row("kind-login", ItemKind::Login, "Harbor Mail")]
    );
    assert_eq!(
        compact(home.recent),
        vec![
            row("kind-identity", ItemKind::Identity, "Passport Profile"),
            row("kind-login", ItemKind::Login, "Harbor Mail"),
        ]
    );
    assert_eq!(core.items(None).expect("items").len(), 10);
    assert_eq!(
        core.items(Some(ItemKind::SecureNote)).expect("items").len(),
        2
    );
}

#[test]
fn lock_drops_the_index_and_refuses_items_home_and_search() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    assert!(core.index.is_some());
    core.lock();
    assert!(core.index.is_none());
    assert!(matches!(core.items(None), Err(MobileError::Locked)));
    assert!(matches!(core.home(), Err(MobileError::Locked)));
    assert!(matches!(
        core.search("harbor", None, 10),
        Err(MobileError::Locked)
    ));
}

#[test]
fn the_exported_session_refuses_items_home_and_search_after_lock() {
    let directory = TestDir::new();
    let path = write_all_kinds(&directory);
    let session = VaultSession::unlock(path, crate::fixtures::FIXTURE_PASSWORD.as_bytes().to_vec())
        .expect("session");
    assert_eq!(session.items(None).expect("items").len(), 10);
    assert!(session.home().is_ok());
    assert_eq!(
        session
            .search("harbor".to_string(), None, 10)
            .expect("search")
            .len(),
        1
    );
    session.lock();
    assert!(matches!(session.items(None), Err(MobileError::Locked)));
    assert!(matches!(
        session.items(Some(ItemKind::Login)),
        Err(MobileError::Locked)
    ));
    assert!(matches!(session.home(), Err(MobileError::Locked)));
    assert!(matches!(
        session.search("harbor".to_string(), None, 10),
        Err(MobileError::Locked)
    ));
}

#[test]
fn a_locked_session_reports_locked_before_judging_the_query() {
    let directory = TestDir::new();
    let mut core = unlocked_all_kinds_core(&directory);
    core.lock();
    assert!(matches!(
        core.search(&"a".repeat(300), None, 10),
        Err(MobileError::Locked)
    ));
}

#[test]
fn the_session_rejects_an_oversized_query() {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    assert!(matches!(
        core.search(&"a".repeat(257), None, 10),
        Err(MobileError::InvalidInput)
    ));
    assert!(core.search(&"a".repeat(256), None, 10).is_ok());
}

#[test]
fn the_exported_session_clamps_the_limit_and_filters_by_kind() {
    let directory = TestDir::new();
    let core = unlocked_all_kinds_core(&directory);
    assert_eq!(core.search("fennick", None, 0).expect("search").len(), 1);
    assert_eq!(core.search("fennick", None, 501).expect("search").len(), 2);
    let cards = core
        .search("fennick", Some(ItemKind::Card), 500)
        .expect("search");
    assert_eq!(ids(cards), vec!["kind-card"]);
}

fn with_changed_field(bytes: &[u8], field: &str) -> Vec<u8> {
    let mut value: serde_json::Value = serde_json::from_slice(bytes).expect("vault json");
    let ciphertext = value[field]["ciphertext"]
        .as_str()
        .expect("ciphertext")
        .to_string();
    let mut chars: Vec<char> = ciphertext.chars().collect();
    let middle = chars.len() / 2;
    chars[middle] = if chars[middle] == 'A' { 'B' } else { 'A' };
    value[field]["ciphertext"] = serde_json::json!(chars.into_iter().collect::<String>());
    serde_json::to_vec(&value).expect("changed bytes")
}

fn unlock_bytes(directory: &TestDir, bytes: &[u8], password: &[u8]) -> Option<MobileError> {
    let path = directory.path("vault.sesame");
    std::fs::write(&path, bytes).expect("vault file");
    let result = VaultSession::unlock(path.to_string_lossy().into_owned(), password.to_vec()).err();
    assert_eq!(std::fs::read(&path).expect("vault file"), bytes);
    assert_eq!(directory.file_count(), 1);
    result
}

#[test]
fn a_truncated_vault_reads_as_damaged_and_not_as_a_wrong_password() {
    let directory = TestDir::new();
    let bytes = fixture_bytes();
    for length in [1, bytes.len() / 2, bytes.len() - 1] {
        assert_eq!(
            unlock_bytes(&directory, &bytes[..length], FIXTURE_PASSWORD.as_bytes()),
            Some(MobileError::VaultDamaged),
            "{length}"
        );
        assert_eq!(
            unlock_bytes(&directory, &bytes[..length], b"fictional wrong password"),
            Some(MobileError::VaultDamaged),
            "{length}"
        );
    }
    assert_eq!(
        unlock_bytes(&directory, bytes, b"fictional wrong password"),
        Some(MobileError::UnlockFailed)
    );
}

#[test]
fn a_changed_payload_byte_reads_as_damaged_with_the_right_password() {
    let directory = TestDir::new();
    let changed = with_changed_field(fixture_bytes(), "payload");
    assert_eq!(
        unlock_bytes(&directory, &changed, FIXTURE_PASSWORD.as_bytes()),
        Some(MobileError::VaultDamaged)
    );
    assert_eq!(
        unlock_bytes(&directory, &changed, b"fictional wrong password"),
        Some(MobileError::UnlockFailed)
    );
}

#[test]
fn a_changed_key_wrap_byte_cannot_be_told_from_a_wrong_password() {
    let directory = TestDir::new();
    let changed = with_changed_field(fixture_bytes(), "keyWrap");
    assert_eq!(
        unlock_bytes(&directory, &changed, FIXTURE_PASSWORD.as_bytes()),
        Some(MobileError::UnlockFailed)
    );
}

#[test]
fn a_damaged_vault_reads_as_damaged_with_a_recovery_kit_too() {
    let directory = TestDir::new();
    let path = directory.path("vault.sesame");
    let bytes = fixture_bytes();
    std::fs::write(&path, &bytes[..bytes.len() / 2]).expect("vault file");
    let result = VaultSession::unlock_recovery(
        path.to_string_lossy().into_owned(),
        b"AAAAA-AAAAA-AAAAA-AAAAA-AAAAA".to_vec(),
    );
    assert!(matches!(result, Err(MobileError::VaultDamaged)));
    assert_eq!(
        std::fs::read(&path).expect("vault file"),
        &bytes[..bytes.len() / 2]
    );
}

#[test]
fn a_vault_file_that_cannot_be_read_says_so_and_not_a_wrong_password() {
    let directory = TestDir::new();
    let path = directory.path("vault.sesame");
    std::fs::create_dir(&path).expect("directory in place of the file");
    let path = path.to_string_lossy().into_owned();

    let password = VaultSession::unlock(path.clone(), FIXTURE_PASSWORD.as_bytes().to_vec());
    let wrong = VaultSession::unlock(path.clone(), b"fictional wrong password".to_vec());
    let recovery = VaultSession::unlock_recovery(path, b"AAAAA-AAAAA-AAAAA-AAAAA-AAAAA".to_vec());

    assert!(matches!(password, Err(MobileError::VaultUnreadable)));
    assert!(matches!(wrong, Err(MobileError::VaultUnreadable)));
    assert!(matches!(recovery, Err(MobileError::VaultUnreadable)));
    assert_eq!(
        MobileError::VaultUnreadable.to_string(),
        "Sesame could not read the vault file."
    );
}

struct IndexingFails;

impl IndexingFails {
    fn begin() -> Self {
        INDEXING_FAILS.with(|flag| flag.set(true));
        Self
    }
}

impl Drop for IndexingFails {
    fn drop(&mut self) {
        INDEXING_FAILS.with(|flag| flag.set(false));
    }
}

#[test]
fn a_payload_that_opens_with_the_right_password_but_cannot_be_indexed_reads_as_damaged() {
    let directory = TestDir::new();
    let _failing = IndexingFails::begin();

    assert_eq!(
        unlock_bytes(&directory, fixture_bytes(), FIXTURE_PASSWORD.as_bytes()),
        Some(MobileError::VaultDamaged)
    );
    assert_eq!(
        unlock_bytes(&directory, fixture_bytes(), b"fictional wrong password"),
        Some(MobileError::UnlockFailed)
    );
}

fn browser(origin: &str) -> FillTarget {
    FillTarget {
        web_origin: Some(origin.to_string()),
        ..target("test.example.browser", &[digest('c')])
    }
}

fn web_login(id: &str, title: &str, url: &str) -> VaultEntry {
    let mut entry = login(id, title);
    entry.url = url.to_string();
    entry.username = format!("{id}@example.test");
    entry.password = "fictional-otter-meadow-42".to_string();
    entry
}

fn login_ids(logins: Vec<LoginSummary>) -> Vec<String> {
    logins.into_iter().map(|login| login.id).collect()
}

#[test]
fn an_app_target_lists_every_login() {
    let directory = TestDir::new();
    let core = unlocked_core(&directory);
    let all = login_ids(core.logins().expect("logins"));
    assert_eq!(
        login_ids(core.logins_for(&app(), "").expect("for app")),
        all
    );
}

#[test]
fn a_web_target_lists_only_logins_saved_for_that_origin() {
    let directory = TestDir::new();
    let core = unlocked_core(&directory);
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://login.example.test"), "")
                .expect("for site")
        ),
        vec![first_id()]
    );
    for origin in [
        "https://example.test",
        "https://evil.login.example.test",
        "https://login.example.test.evil.test",
        "https://login.example.test:8443",
        "https://192.0.2.10",
    ] {
        assert!(
            core.logins_for(&browser(origin), "")
                .expect("for site")
                .is_empty(),
            "{origin}"
        );
    }
}

#[test]
fn web_matches_list_exact_addresses_before_www_aliases_and_skip_unusable_logins() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries.clear();
        payload
            .entries
            .push(web_login("id-alias", "Alpha", "https://www.northwind.test"));
        payload.entries.push(web_login(
            "id-exact",
            "Zulu",
            "https://northwind.test/sign-in",
        ));
        let mut never = web_login("id-never", "Never", "https://northwind.test");
        never.match_rule = MatchRule::Never;
        payload.entries.push(never);
        let mut empty = web_login("id-empty", "Empty", "https://northwind.test");
        empty.password.clear();
        payload.entries.push(empty);
        payload
            .entries
            .push(web_login("id-other", "Other", "https://other.test"));
    });
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://northwind.test"), "")
                .expect("matches")
        ),
        vec!["id-exact".to_string(), "id-alias".to_string()]
    );
}

#[test]
fn web_matches_are_capped() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries.clear();
        for index in 0..40 {
            payload.entries.push(web_login(
                &format!("id-{index:02}"),
                &format!("Login {index:02}"),
                "https://northwind.test",
            ));
        }
    });
    let matches = core
        .logins_for(&browser("https://northwind.test"), "")
        .expect("matches");
    assert_eq!(matches.len(), MAX_MATCHING_LOGINS);
}

#[test]
fn a_malformed_web_target_is_refused() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    for origin in [
        "login.example.test",
        "http://login.example.test",
        "https://login.example.test/",
    ] {
        assert!(matches!(
            core.logins_for(&browser(origin), ""),
            Err(MobileError::InvalidInput)
        ));
        assert!(matches!(
            core.begin_release(Instant::now(), &first_id(), &browser(origin)),
            Err(MobileError::InvalidInput)
        ));
    }
}

#[test]
fn a_login_for_another_site_is_never_released_to_a_web_target() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    for origin in [
        "https://evil.test",
        "https://login.example.test.evil.test",
        "https://example.test",
    ] {
        assert!(matches!(
            core.begin_release(now, &first_id(), &browser(origin)),
            Err(MobileError::ReleaseRefused)
        ));
    }
    assert!(core.pending.is_empty());
    let site = browser("https://login.example.test");
    let ticket = core.begin_release(now, &first_id(), &site).expect("ticket");
    let released = core.redeem(now, &ticket, &site).expect("released");
    assert_eq!(released.password, FIXTURE_FIRST_PASSWORD.as_bytes());
}

#[test]
fn a_web_ticket_is_redeemed_only_for_the_same_origin() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let site = browser("https://login.example.test");
    for presented in [
        browser("https://evil.test"),
        browser("https://www.login.example.test"),
        target("test.example.browser", &[digest('c')]),
    ] {
        let ticket = core.begin_release(now, &first_id(), &site).expect("ticket");
        assert!(matches!(
            core.redeem(now, &ticket, &presented),
            Err(MobileError::ReleaseRefused)
        ));
    }
    let app_ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    assert!(matches!(
        core.redeem(now, &app_ticket, &browser("https://login.example.test")),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_web_ticket_is_refused_when_the_login_moves_to_another_site() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let site = browser("https://login.example.test");
    let ticket = core.begin_release(now, &first_id(), &site).expect("ticket");
    edit_payload(&mut core, |payload| {
        let mut updated = payload.entries[0].clone();
        updated.url = "https://evil.test".to_string();
        *payload = payload_with_saved_login(payload, updated, None, 10).expect("saved login");
    });
    assert!(matches!(
        core.redeem(now, &ticket, &site),
        Err(MobileError::ReleaseRefused)
    ));
    assert!(matches!(
        core.begin_release(now, &first_id(), &site),
        Err(MobileError::ReleaseRefused)
    ));
}

fn with_extra_addresses(core: &mut SessionCore, extra: &[&str]) {
    let extra: Vec<String> = extra.iter().map(|url| url.to_string()).collect();
    edit_payload(core, |payload| {
        payload.entries[0].urls = extra;
        payload.entries[0].match_rule = MatchRule::Site;
    });
}

#[test]
fn a_web_target_lists_a_login_saved_with_a_matching_extra_address() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(
        &mut core,
        &[
            "not a url",
            "http://plain.example.test",
            "https://accounts.northwind-id.test/sign-in",
        ],
    );
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://accounts.northwind-id.test"), "")
                .expect("for extra address")
        ),
        vec![first_id()]
    );
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://sso.northwind-id.test"), "")
                .expect("for the same site")
        ),
        vec![first_id()]
    );
    for origin in [
        "https://sso.northwind-id.test:8443",
        "https://accounts.northwind-id.test.evil.test",
        "https://plain.example.net",
    ] {
        assert!(
            core.logins_for(&browser(origin), "")
                .expect("for site")
                .is_empty(),
            "{origin}"
        );
    }
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://login.example.test"), "")
                .expect("for main address")
        ),
        vec![first_id()]
    );
}

#[test]
fn a_never_login_is_not_listed_or_released_for_an_extra_address() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://accounts.northwind-id.test"]);
    let page = browser("https://accounts.northwind-id.test");
    assert_eq!(
        login_ids(core.logins_for(&page, "").expect("listed")),
        vec![first_id()]
    );
    edit_payload(&mut core, |payload| {
        payload.entries[0].match_rule = MatchRule::Never;
    });
    assert!(core.logins_for(&page, "").expect("listed").is_empty());
    assert!(matches!(
        core.begin_release(Instant::now(), &first_id(), &page),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn an_exact_rule_login_is_not_listed_or_released_for_an_extra_address() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://accounts.northwind-id.test"]);
    let page = browser("https://accounts.northwind-id.test");
    assert_eq!(
        login_ids(core.logins_for(&page, "").expect("listed")),
        vec![first_id()]
    );
    edit_payload(&mut core, |payload| {
        payload.entries[0].match_rule = MatchRule::Exact;
    });
    assert!(core.logins_for(&page, "").expect("listed").is_empty());
    assert!(matches!(
        core.begin_release(Instant::now(), &first_id(), &page),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_login_is_released_to_a_page_that_matches_an_extra_address_only() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://accounts.northwind-id.test"]);
    let now = Instant::now();
    let extra = browser("https://accounts.northwind-id.test");
    let ticket = core
        .begin_release(now, &first_id(), &extra)
        .expect("ticket");
    let released = core.redeem(now, &ticket, &extra).expect("released");
    assert_eq!(released.password, FIXTURE_FIRST_PASSWORD.as_bytes());
    for origin in [
        "https://evil.test",
        "https://accounts.northwind-id.test.evil.test",
        "https://sso.northwind-id.test:8443",
    ] {
        assert!(matches!(
            core.begin_release(now, &first_id(), &browser(origin)),
            Err(MobileError::ReleaseRefused)
        ));
    }
    let sibling = browser("https://sso.northwind-id.test");
    let ticket = core
        .begin_release(now, &first_id(), &sibling)
        .expect("ticket for the same site");
    assert!(core.redeem(now, &ticket, &sibling).is_ok());
}

#[test]
fn a_ticket_for_an_extra_address_is_bound_to_that_page() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://accounts.northwind-id.test"]);
    let now = Instant::now();
    let extra = browser("https://accounts.northwind-id.test");
    let main = browser("https://login.example.test");
    let ticket = core
        .begin_release(now, &first_id(), &extra)
        .expect("ticket");
    assert!(matches!(
        core.redeem(now, &ticket, &main),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_ticket_is_refused_after_the_matching_extra_address_is_removed() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://accounts.northwind-id.test"]);
    let now = Instant::now();
    let extra = browser("https://accounts.northwind-id.test");
    let ticket = core
        .begin_release(now, &first_id(), &extra)
        .expect("ticket");
    with_extra_addresses(&mut core, &[]);
    assert!(matches!(
        core.redeem(now, &ticket, &extra),
        Err(MobileError::ReleaseRefused)
    ));
    assert!(matches!(
        core.begin_release(now, &first_id(), &extra),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn the_session_lists_logins_for_a_web_target() {
    let directory = TestDir::new();
    let path = write_fixture(&directory);
    let session =
        VaultSession::unlock(path, FIXTURE_PASSWORD.as_bytes().to_vec()).expect("session");
    assert_eq!(
        login_ids(
            session
                .logins_for(browser("https://login.example.test"), String::new())
                .expect("matches")
        ),
        vec![first_id()]
    );
}

fn set_never_fill(core: &mut SessionCore) {
    edit_payload(core, |payload| {
        payload.entries[0].match_rule = MatchRule::Never;
    });
}

#[test]
fn a_never_fill_login_is_not_listed_for_an_app_target() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    set_never_fill(&mut core);
    let listed = login_ids(core.logins_for(&app(), "").expect("for app"));
    assert!(
        !listed.contains(&first_id()),
        "the login set to Never fill was offered to an app: {listed:?}"
    );
}

#[test]
fn a_never_fill_login_is_not_released_to_an_app_target() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    set_never_fill(&mut core);
    let now = Instant::now();
    let released = core
        .begin_release(now, &first_id(), &app())
        .and_then(|ticket| core.redeem(now, &ticket, &app()));
    assert!(
        released.is_err(),
        "the login set to Never fill was released to an app"
    );
}

#[test]
fn a_login_set_to_never_fill_while_an_app_release_is_pending_is_not_released() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &app())
        .expect("ticket");
    set_never_fill(&mut core);
    assert!(matches!(
        core.redeem(now, &ticket, &app()),
        Err(MobileError::ReleaseRefused)
    ));
}

#[test]
fn a_login_is_not_released_to_an_ip_page_through_an_extra_address() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["https://192.0.2.10/login"]);
    let page = browser("https://192.0.2.10");
    let listed = login_ids(core.logins_for(&page, "").expect("for ip page"));
    assert!(
        listed.is_empty(),
        "a login was offered on an IP page through an extra address: {listed:?}"
    );
    let now = Instant::now();
    assert!(
        core.begin_release(now, &first_id(), &page).is_err(),
        "a ticket was issued for the IP page"
    );
}

#[test]
fn a_login_is_listed_for_a_loopback_page_only_through_its_main_address() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    with_extra_addresses(&mut core, &["http://localhost"]);
    assert!(core
        .logins_for(&browser("http://localhost"), "")
        .expect("for loopback page")
        .is_empty());
    edit_payload(&mut core, |payload| {
        payload.entries[0].url = "http://localhost".to_string();
    });
    assert_eq!(
        login_ids(
            core.logins_for(&browser("http://localhost"), "")
                .expect("for loopback page")
        ),
        vec![first_id()]
    );
}

#[test]
fn site_matches_are_listed_after_exact_and_alias_matches() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries.clear();
        let mut site = web_login("id-site", "Alpha", "https://northwind.test");
        site.match_rule = MatchRule::Site;
        payload.entries.push(site);
        payload.entries.push(web_login(
            "id-alias",
            "Bravo",
            "https://login.northwind.test",
        ));
        payload.entries.push(web_login(
            "id-exact",
            "Charlie",
            "https://www.login.northwind.test",
        ));
    });
    assert_eq!(
        login_ids(
            core.logins_for(&browser("https://www.login.northwind.test"), "")
                .expect("matches")
        ),
        vec![
            "id-exact".to_string(),
            "id-alias".to_string(),
            "id-site".to_string()
        ]
    );
}

#[test]
fn an_exact_rule_login_is_not_listed_for_a_sibling_host() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries[0].url = "https://app.northwind.test".to_string();
        payload.entries[0].match_rule = MatchRule::Exact;
    });
    assert!(core
        .logins_for(&browser("https://evil.northwind.test"), "")
        .expect("for sibling")
        .is_empty());
    let now = Instant::now();
    assert!(core
        .begin_release(now, &first_id(), &browser("https://evil.northwind.test"))
        .is_err());
}

#[test]
fn a_site_rule_login_is_listed_and_released_for_a_sibling_host() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries[0].url = "https://app.northwind.test".to_string();
        payload.entries[0].match_rule = MatchRule::Site;
    });
    let sibling = browser("https://login.northwind.test");
    assert_eq!(
        login_ids(core.logins_for(&sibling, "").expect("for sibling")),
        vec![first_id()]
    );
    let now = Instant::now();
    let ticket = core
        .begin_release(now, &first_id(), &sibling)
        .expect("ticket");
    assert!(core.redeem(now, &ticket, &sibling).is_ok());
}

fn app_login(id: &str, title: &str, url: &str, last_used_at: Option<u64>) -> VaultEntry {
    let mut entry = web_login(id, title, url);
    entry.last_used_at = last_used_at;
    entry
}

#[test]
fn an_app_lists_its_likely_logins_first_and_keeps_every_other_login() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        let mut never = app_login("id-never", "Northwind", "https://northwind.test", None);
        never.match_rule = MatchRule::Never;
        payload.entries = vec![
            app_login("id-other", "Alpha", "https://alpha.test", Some(90)),
            app_login("id-name", "Northwind work", "https://sso.test", Some(80)),
            app_login("id-old", "Mail", "https://mail.northwind.test", Some(10)),
            app_login("id-new", "Shop", "https://shop.northwind.test", Some(20)),
            never,
        ];
    });
    let northwind = target("test.northwind.mobile", &[digest('a')]);
    let listed = core.logins_for(&northwind, "Northwind").expect("for app");
    let rows: Vec<(&str, bool)> = listed
        .iter()
        .map(|login| (login.id.as_str(), login.likely))
        .collect();
    assert_eq!(
        rows,
        vec![
            ("id-new", true),
            ("id-old", true),
            ("id-name", true),
            ("id-other", false),
        ]
    );
}

#[test]
fn an_app_name_that_looks_right_never_changes_what_a_website_may_use() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries = vec![web_login("id-a", "Northwind", "https://northwind.test")];
    });
    let page = browser("https://northwind.evil.test");
    assert!(core
        .logins_for(&page, "Northwind")
        .expect("for site")
        .is_empty());
}

#[test]
fn the_login_used_last_comes_first_among_equal_website_matches() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries = vec![
            app_login("id-old", "A", "https://northwind.test", Some(10)),
            app_login("id-new", "B", "https://northwind.test", Some(20)),
            app_login("id-alias", "C", "https://www.northwind.test", Some(30)),
        ];
    });
    let page = browser("https://northwind.test");
    assert_eq!(
        login_ids(core.logins_for(&page, "").expect("for site")),
        ["id-new", "id-old", "id-alias"]
    );
}

#[test]
fn a_login_kept_to_another_address_of_the_site_is_named_but_never_released() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        let mut extra = web_login("id-extra", "Extra", "https://other.test");
        extra.urls = vec!["https://login.northwind.test".to_string()];
        let mut never = web_login("id-never", "Never", "https://northwind.test");
        never.match_rule = MatchRule::Never;
        let mut empty = web_login("id-empty", "Empty", "https://northwind.test");
        empty.password.clear();
        payload.entries = vec![
            web_login("id-near", "Near", "https://northwind.test"),
            extra,
            never,
            empty,
            web_login("id-far", "Far", "https://northwind.example"),
        ];
    });
    let page = browser("https://login.northwind.test");
    assert!(core.logins_for(&page, "").expect("for site").is_empty());
    let named = login_ids(core.logins_kept_to_one_address(&page).expect("named"));
    assert_eq!(named, ["id-extra", "id-near"]);
    for id in named {
        assert!(matches!(
            core.begin_release(Instant::now(), &id, &page),
            Err(MobileError::ReleaseRefused)
        ));
    }
    let own_page = browser("https://northwind.test");
    assert_eq!(
        login_ids(core.logins_kept_to_one_address(&own_page).expect("named")),
        ["id-extra"]
    );
    assert!(core
        .logins_kept_to_one_address(&app())
        .expect("for app")
        .is_empty());
}

#[test]
fn a_login_with_only_an_email_shows_and_fills_the_email() {
    let directory = TestDir::new();
    let mut core = unlocked_core(&directory);
    edit_payload(&mut core, |payload| {
        payload.entries[0].username = String::new();
        payload.entries[0].email = "river.otter@example.test".to_string();
    });
    let now = Instant::now();
    let site = browser("https://login.example.test");
    let listed = core.logins_for(&site, "").expect("for site");
    assert_eq!(listed[0].username, "river.otter@example.test");
    let ticket = core.begin_release(now, &first_id(), &site).expect("ticket");
    let released = core.redeem(now, &ticket, &site).expect("released");
    assert_eq!(released.username, b"river.otter@example.test");
}
