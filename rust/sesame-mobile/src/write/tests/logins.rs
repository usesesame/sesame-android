use crate::error::{MobileError, ValidationReason};
use crate::search::ItemKind;
use crate::session::SessionCore;
use crate::test_support::TestDir;
use crate::write_support::*;
use sesame_core::types::Passkey;

fn login(title: &str) -> ItemDraft {
    ItemDraft::new(ItemKind::Login, title)
}

fn edit(revision: u32) -> ItemDraft {
    ItemDraft::edit(ItemKind::Login, LOGIN_ID, revision, "Harbor Mail")
}

#[test]
fn a_login_is_created_normalised_and_survives_reopening() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        login("  New Login  ")
            .with_tags(&["work, home", "work"])
            .with_folder(FOLDER_ID)
            .with_field("url", "new.example.test")
            .with_field("urls", "https://alt.example.test")
            .with_field("urls", "https://alt.example.test")
            .with_field("username", " ada ")
            .with_field("email", " ada@example.test ")
            .with_field("notes", "a note")
            .with_field("recoveryEmail", "recover@example.test")
            .with_field("recoveryPhone", "+370 600 00000")
            .with_secret("password", "fresh-pass")
            .with_secret("backupCodes", "aaa-111\nbbb-222, ccc-333\n\n")
            .with_totp(SEED),
    )
    .expect("saved");
    assert_eq!(summary.kind, ItemKind::Login);
    assert_eq!(summary.title, "New Login");
    assert_eq!(summary.subtitle, "ada");
    assert!(!summary.favourite);
    let entry = stored_login(&core, &summary.id);
    assert_eq!(entry.url, "https://new.example.test");
    assert_eq!(
        entry.urls,
        ["https://new.example.test", "https://alt.example.test"]
    );
    assert_eq!(entry.username, "ada");
    assert_eq!(entry.email, "ada@example.test");
    assert_eq!(entry.password, "fresh-pass");
    assert_eq!(entry.totp.as_deref(), Some(SEED));
    assert_eq!(entry.backup_codes, ["aaa-111", "bbb-222", "ccc-333"]);
    assert_eq!(
        entry.recovery_email.as_deref(),
        Some("recover@example.test")
    );
    assert_eq!(entry.recovery_phone.as_deref(), Some("+370 600 00000"));
    assert_eq!(entry.notes.as_deref(), Some("a note"));
    assert_eq!(entry.tags, ["work", "home"]);
    assert_eq!(entry.folder_id.as_deref(), Some(FOLDER_ID));
    assert_eq!(entry.revision, 1);
    assert_eq!(entry.created_at, NOW);
    assert_eq!(entry.updated_at, NOW);
    assert_eq!(entry.password_updated_at, NOW);
    assert!(!entry.favourite);

    let again = stored_login(&reopened(&directory), &summary.id);
    assert_eq!(again.password, "fresh-pass");
    assert_eq!(again.totp.as_deref(), Some(SEED));
    assert_eq!(again.backup_codes, entry.backup_codes);
    assert_eq!(history_len(&core, &summary.id), 0);
}

#[test]
fn a_login_tag_over_100_characters_is_dropped_and_one_of_100_is_kept() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let at_limit = text_of(100);
    let summary = save(
        &mut core,
        login("Tags").with_tags(&[&at_limit, &text_of(101), "short"]),
    )
    .expect("saved");
    assert_eq!(
        stored_login(&core, &summary.id).tags,
        [at_limit, "short".to_string()]
    );
}

#[test]
fn a_new_login_may_use_a_chosen_id_but_not_a_taken_one() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(&mut core, login("Chosen").with_id("login-chosen")).expect("saved");
    assert_eq!(summary.id, "login-chosen");
    assert_rejected(
        &mut core,
        &directory,
        login("Again").with_id("login-chosen"),
        MobileError::IdTaken,
    );
}

#[test]
fn login_limits_accept_the_maximum_and_refuse_one_more() {
    let too_long_fields = invalid(ValidationReason::TooLong, "fields");
    let cases: Vec<(&str, ItemDraft, ItemDraft, MobileError)> = vec![
        (
            "notes",
            login("L").with_field("notes", &text_of(20_000)),
            login("L").with_field("notes", &text_of(20_001)),
            invalid(ValidationReason::TooLong, "notes"),
        ),
        (
            "url",
            login("L").with_field("url", &web_address_of(2_048)),
            login("L").with_field("url", &web_address_of(2_049)),
            too_long_fields,
        ),
        (
            "extra url",
            login("L").with_field("urls", &web_address_of(2_048)),
            login("L").with_field("urls", &web_address_of(2_049)),
            invalid(ValidationReason::TooLong, "fields"),
        ),
        (
            "username",
            login("L").with_field("username", &text_of(2_048)),
            login("L").with_field("username", &text_of(2_049)),
            invalid(ValidationReason::TooLong, "fields"),
        ),
        (
            "email",
            login("L").with_field("email", &text_of(2_048)),
            login("L").with_field("email", &text_of(2_049)),
            invalid(ValidationReason::TooLong, "fields"),
        ),
        (
            "password",
            login("L").with_secret("password", &text_of(8_192)),
            login("L").with_secret("password", &text_of(8_193)),
            invalid(ValidationReason::TooLong, "fields"),
        ),
        (
            "backup code length",
            login("L").with_secret("backupCodes", &text_of(512)),
            login("L").with_secret("backupCodes", &text_of(513)),
            invalid(ValidationReason::TooLong, "backupCodes"),
        ),
        (
            "backup code count",
            login("L").with_secret("backupCodes", &"c\n".repeat(1_000)),
            login("L").with_secret("backupCodes", &"c\n".repeat(1_001)),
            invalid(ValidationReason::TooLong, "backupCodes"),
        ),
    ];
    for (name, at_limit, past_limit, expected) in cases {
        let directory = TestDir::new();
        let mut core = writable_core(&directory);
        save(&mut core, at_limit).unwrap_or_else(|error| panic!("{name} at the limit: {error:?}"));
        assert_rejected(&mut core, &directory, past_limit, expected);
    }
}

#[test]
fn the_extra_address_count_is_limited_to_100() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let many = |count: usize| {
        let mut draft = login("L");
        for index in 0..count {
            draft = draft.with_field("urls", &format!("https://site{index}.example.test"));
        }
        draft
    };
    save(&mut core, many(100)).expect("one hundred");
    assert_rejected(
        &mut core,
        &directory,
        many(101),
        invalid(ValidationReason::TooLong, "fields"),
    );
}

#[test]
fn the_login_folder_id_has_a_128_character_limit_and_must_exist() {
    let long_id = text_of(128);
    let directory = TestDir::new();
    let folder_id = long_id.clone();
    let mut core = writable_core_with(&directory, move |payload| {
        payload.folders.push(sesame_core::types::Folder {
            id: folder_id,
            name: "Long".to_string(),
        });
    });
    let summary = save(&mut core, login("Filed").with_folder(&long_id)).expect("saved");
    assert_eq!(
        stored_login(&core, &summary.id).folder_id.as_deref(),
        Some(long_id.as_str())
    );
    assert_rejected(
        &mut core,
        &directory,
        login("Filed").with_folder(&text_of(129)),
        invalid(ValidationReason::Invalid, "folderId"),
    );
    assert_rejected(
        &mut core,
        &directory,
        login("Filed").with_folder("missing-folder"),
        invalid(ValidationReason::FolderMissing, "folderId"),
    );
}

#[test]
fn website_addresses_must_be_usable_http_or_https_addresses() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        login("L").with_field("url", "https://"),
        invalid(ValidationReason::Invalid, "url"),
    );
    assert_rejected(
        &mut core,
        &directory,
        login("L").with_field("urls", "https://"),
        invalid(ValidationReason::Invalid, "urls"),
    );
}

#[test]
fn an_empty_title_and_a_missing_title_are_required() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        login("   "),
        invalid(ValidationReason::Required, "title"),
    );
}

#[test]
fn totp_is_kept_when_absent_cleared_when_empty_replaced_when_valid() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(&mut core, edit(3)).expect("absent");
    assert_eq!(stored_login(&core, LOGIN_ID).totp.as_deref(), Some(SEED));

    let mut replace = edit(4);
    replace = replace.with_totp(OTHER_SEED);
    save(&mut core, replace).expect("replaced");
    assert_eq!(
        stored_login(&core, LOGIN_ID).totp.as_deref(),
        Some(OTHER_SEED)
    );

    let link = "otpauth://totp/Example:ada?secret=JBSWY3DPEHPK3PXP&issuer=Example";
    save(&mut core, edit(5).with_totp(link)).expect("link");
    assert_eq!(stored_login(&core, LOGIN_ID).totp.as_deref(), Some(link));

    save(&mut core, edit(6).with_totp("")).expect("cleared");
    assert_eq!(stored_login(&core, LOGIN_ID).totp, None);

    save(&mut core, edit(7)).expect("absent on a login without a seed");
    assert_eq!(stored_login(&core, LOGIN_ID).totp, None);

    save(&mut core, edit(8).with_totp(SEED)).expect("set again");
    save(&mut core, edit(9).with_totp("   ")).expect("blank clears");
    assert_eq!(stored_login(&core, LOGIN_ID).totp, None);
}

#[test]
fn an_invalid_totp_is_refused_without_writing_or_echoing_it() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let secret = "not-base32-needle-1!";
    let before = snapshot(&core, &directory);
    let error = save(&mut core, edit(3).with_totp(secret)).expect_err("refused");
    assert_eq!(error, invalid(ValidationReason::Invalid, "totp"));
    assert!(!format!("{error:?}{error}").contains(secret));
    assert_untouched(&core, &directory, &before);
    assert_eq!(stored_login(&core, LOGIN_ID).totp.as_deref(), Some(SEED));

    assert_rejected(
        &mut core,
        &directory,
        login("New").with_totp(secret),
        invalid(ValidationReason::Invalid, "totp"),
    );
}

#[test]
fn a_new_login_without_totp_or_with_an_empty_one_has_none() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let absent = save(&mut core, login("A")).expect("absent");
    let empty = save(&mut core, login("B").with_totp("")).expect("empty");
    assert_eq!(stored_login(&core, &absent.id).totp, None);
    assert_eq!(stored_login(&core, &empty.id).totp, None);
}

#[test]
fn a_totp_secret_must_be_valid_utf8() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let mut draft = edit(3);
    draft.totp = Some(vec![0xff, 0xfe, 0x41]);
    assert_rejected(
        &mut core,
        &directory,
        draft,
        invalid(ValidationReason::Invalid, "totp"),
    );
}

#[test]
fn an_edit_keeps_what_the_desktop_keeps_and_bumps_revision_and_time() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let summary = save(
        &mut core,
        edit(3)
            .with_folder(FOLDER_ID)
            .with_tags(&["fresh-tag"])
            .with_field("url", "https://mail.example.test")
            .with_field("username", "river-two")
            .keeping("password")
            .keeping("backupCodes"),
    )
    .expect("edited");
    assert_eq!(summary.subtitle, "river-two");
    assert!(summary.favourite);
    assert_eq!(summary.last_used_at, Some(OLD_USED));
    let entry = stored_login(&core, LOGIN_ID);
    assert_eq!(entry.created_at, OLD_CREATED);
    assert_eq!(entry.updated_at, NOW);
    assert_eq!(entry.revision, 4);
    assert!(entry.favourite);
    assert_eq!(entry.last_used_at, Some(OLD_USED));
    assert_eq!(entry.import_source.as_deref(), Some("fictional-import"));
    assert!(entry.legacy_fields.is_empty());
    assert_eq!(entry.custom_fields.len(), 1);
    assert_eq!(entry.custom_fields[0].label, "Old PIN");
    assert_eq!(entry.custom_fields[0].value, "legacy-secret");
    assert_eq!(entry.custom_fields[0].kind, "secret");
    assert_eq!(entry.password, OLD_LOGIN_PASSWORD);
    assert_eq!(entry.backup_codes, [OLD_BACKUP_CODE]);
    assert_eq!(entry.totp.as_deref(), Some(SEED));
    assert_eq!(entry.tags, ["fresh-tag"]);
    assert_eq!(entry.folder_id.as_deref(), Some(FOLDER_ID));
    assert_eq!(history_len(&core, LOGIN_ID), 1);
    let again = stored_login(&reopened(&directory), LOGIN_ID);
    assert_eq!(again.revision, 4);
    assert_eq!(again.password, OLD_LOGIN_PASSWORD);
}

#[test]
fn a_login_edit_applies_the_folder_in_the_draft_like_the_desktop() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(&mut core, edit(3).with_folder(SECOND_FOLDER_ID)).expect("moved");
    assert_eq!(
        stored_login(&core, LOGIN_ID).folder_id.as_deref(),
        Some(SECOND_FOLDER_ID)
    );
    save(&mut core, edit(4)).expect("cleared");
    assert_eq!(stored_login(&core, LOGIN_ID).folder_id, None);
}

#[test]
fn an_edit_of_a_login_without_a_creation_time_takes_the_save_time() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    adjust(&mut core, |payload| payload.entries[0].created_at = 0);
    save(&mut core, edit(3)).expect("edited");
    assert_eq!(stored_login(&core, LOGIN_ID).created_at, NOW);
}

#[test]
fn history_holds_the_previous_login_values() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        edit(3)
            .with_field("username", "renamed")
            .with_secret("password", "brand-new-secret"),
    )
    .expect("edited");
    let payload = payload_of(&core);
    let captured = payload.history.first().expect("history entry");
    let sesame_core::types::TaggedItem::Login(old) = &captured.item else {
        panic!("not a login");
    };
    assert_eq!(old.username, "river");
    assert_eq!(old.password, OLD_LOGIN_PASSWORD);
    assert_eq!(old.revision, 3);
}

#[test]
fn the_password_stamp_follows_the_desktop_rules() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(&mut core, edit(3).keeping("password")).expect("kept");
    assert_eq!(
        stored_login(&core, LOGIN_ID).password_updated_at,
        OLD_PASSWORD_STAMP
    );
    save(&mut core, edit(4)).expect("unlisted keeps the password");
    let entry = stored_login(&core, LOGIN_ID);
    assert_eq!(entry.password, OLD_LOGIN_PASSWORD);
    assert_eq!(entry.password_updated_at, OLD_PASSWORD_STAMP);
    save(&mut core, edit(5).keeping_empty("password")).expect("empty keeps");
    assert_eq!(
        stored_login(&core, LOGIN_ID).password_updated_at,
        OLD_PASSWORD_STAMP
    );
    save(
        &mut core,
        edit(6).with_secret("password", OLD_LOGIN_PASSWORD),
    )
    .expect("same");
    assert_eq!(
        stored_login(&core, LOGIN_ID).password_updated_at,
        OLD_PASSWORD_STAMP
    );
    save(&mut core, edit(7).with_secret("password", "changed-secret")).expect("changed");
    let entry = stored_login(&core, LOGIN_ID);
    assert_eq!(entry.password, "changed-secret");
    assert_eq!(entry.password_updated_at, NOW);
}

#[test]
fn an_unchanged_password_with_no_earlier_stamp_takes_the_save_time() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    adjust(&mut core, |payload| {
        payload.entries[0].password_updated_at = 0
    });
    save(
        &mut core,
        edit(3).with_secret("password", OLD_LOGIN_PASSWORD),
    )
    .expect("same");
    assert_eq!(stored_login(&core, LOGIN_ID).password_updated_at, NOW);
}

#[test]
fn backup_codes_are_kept_replaced_or_cleared_by_their_slot() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(&mut core, edit(3).keeping("backupCodes")).expect("kept");
    assert_eq!(
        stored_login(&core, LOGIN_ID).backup_codes,
        [OLD_BACKUP_CODE]
    );
    save(&mut core, edit(4).keeping_empty("backupCodes")).expect("kept empty");
    assert_eq!(
        stored_login(&core, LOGIN_ID).backup_codes,
        [OLD_BACKUP_CODE]
    );
    save(
        &mut core,
        edit(5).with_secret("backupCodes", "new-1\nnew-2"),
    )
    .expect("replaced");
    assert_eq!(
        stored_login(&core, LOGIN_ID).backup_codes,
        ["new-1", "new-2"]
    );
    save(&mut core, edit(6)).expect("cleared");
    assert!(stored_login(&core, LOGIN_ID).backup_codes.is_empty());
}

#[test]
fn recovery_not_applicable_clears_recovery_details_unless_the_codes_are_kept() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(
        &mut core,
        edit(3).with_field("recoveryNotApplicable", "true"),
    )
    .expect("edited");
    let entry = stored_login(&core, LOGIN_ID);
    assert!(entry.recovery_not_applicable);
    assert!(entry.backup_codes.is_empty());
    assert_eq!(entry.recovery_email, None);
}

#[test]
fn the_password_buffer_is_taken_as_utf8_text() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        edit(3).with_secret_bytes("password", vec![0xff, 0xfe, 0x41]),
        invalid(ValidationReason::Invalid, "password"),
    );
}

#[test]
fn a_login_tag_over_64_kib_is_refused_not_dropped() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    assert_rejected(
        &mut core,
        &directory,
        login("Tags").with_tags(&[&text_of(64 * 1024 + 1)]),
        invalid(ValidationReason::TooLong, "tags"),
    );
}

#[test]
fn a_browser_filling_rule_is_saved_and_an_edit_that_leaves_it_out_keeps_it() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let rule = |core: &SessionCore| {
        core.item_detail(LOGIN_ID)
            .expect("detail")
            .fields
            .into_iter()
            .find(|field| field.key == "matchRule")
            .map(|field| field.value)
    };
    assert_eq!(rule(&core), None);
    save(&mut core, edit(3).with_field("matchRule", "site")).expect("saved");
    assert_eq!(rule(&core).as_deref(), Some("site"));
    save(&mut core, edit(4)).expect("saved");
    assert_eq!(rule(&core).as_deref(), Some("site"));
    save(&mut core, edit(5).with_field("matchRule", "never")).expect("saved");
    assert_eq!(rule(&core).as_deref(), Some("never"));
    save(&mut core, edit(6).with_field("matchRule", "exact")).expect("saved");
    assert_eq!(rule(&core), None);
}

#[test]
fn an_unknown_browser_filling_rule_is_refused() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let refused = save(&mut core, edit(3).with_field("matchRule", "anywhere")).err();
    assert_eq!(
        refused,
        Some(MobileError::invalid(ValidationReason::Invalid, "matchRule"))
    );
}

const PASSKEY_PRIVATE_KEY: &str = "fictional-passkey-private-key";

fn passkey(credential_id: &str, username: &str) -> Passkey {
    let mut passkey = Passkey::default();
    passkey.credential_id = credential_id.to_string();
    passkey.rp_id = "mail.example.test".to_string();
    passkey.user_handle = "fictional-handle".to_string();
    passkey.username = username.to_string();
    passkey.private_key = PASSKEY_PRIVATE_KEY.to_string();
    passkey.created_at = OLD_CREATED;
    passkey
}

fn assert_passkey_kept(core: &SessionCore, step: &str) {
    let entry = stored_login(core, LOGIN_ID);
    assert_eq!(entry.passkeys.len(), 1, "after {step}");
    assert_eq!(entry.passkeys[0].credential_id, "passkey-a", "after {step}");
    assert_eq!(
        entry.passkeys[0].private_key, PASSKEY_PRIVATE_KEY,
        "after {step}"
    );
}

#[test]
fn a_login_keeps_its_passkeys_through_every_change() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    adjust(&mut core, |payload| {
        payload.entries[0].passkeys = vec![passkey("passkey-a", "river")];
    });
    save(&mut core, edit(3).with_field("username", "river-two")).expect("edited");
    assert_passkey_kept(&core, "an edit");
    core.set_favourite(LOGIN_ID, false).expect("favourite");
    assert_passkey_kept(&core, "a favourite change");
    core.set_item_folder(LOGIN_ID, Some(SECOND_FOLDER_ID))
        .expect("moved");
    assert_passkey_kept(&core, "a move");
    let revision = stored_login(&core, LOGIN_ID).revision;
    core.delete_item(LOGIN_ID, revision).expect("trashed");
    core.restore_item(LOGIN_ID).expect("restored");
    assert_passkey_kept(&core, "Trash and back");
    assert_passkey_kept(&reopened(&directory), "reopening");
}

#[test]
fn restoring_a_version_from_before_the_passkey_keeps_the_passkey() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    save(&mut core, edit(3).with_field("username", "river-two")).expect("edited");
    adjust(&mut core, |payload| {
        payload.entries[0].passkeys = vec![passkey("passkey-a", "river")];
    });
    let version = core.history(LOGIN_ID).expect("history")[0].version.clone();
    core.restore_version(LOGIN_ID, &version).expect("restored");
    assert_eq!(stored_login(&core, LOGIN_ID).username, "river");
    assert_passkey_kept(&core, "an older version");
}
