use super::*;
use sesame_core::types::VaultEntry;

fn existing_login(title: &str, url: &str, username: &str, password: &str) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = format!("existing-{title}");
    entry.title = title.to_string();
    entry.url = url.to_string();
    entry.username = username.to_string();
    entry.password = password.to_string();
    entry.revision = 1;
    entry
}

#[test]
fn the_preview_counts_missing_addresses_and_missing_codes() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = core
        .preview_import("bitwarden-csv", BITWARDEN_CSV.as_bytes())
        .expect("preview");
    assert_eq!(preview.total_entries, 2);
    assert_eq!(preview.missing_urls, 1);
    assert_eq!(preview.no_totp, 1);
    assert_eq!(preview.invalid_urls, 0);
    assert_eq!(preview.invalid_totp, 0);
    assert_eq!(preview.exact_duplicates, 0);
    assert_eq!(preview.account_conflicts, 0);
    assert_eq!(preview.duplicate_entries, 0);
}

#[test]
fn an_unusable_secret_or_address_is_counted_and_cleared_before_it_can_be_saved() {
    let export = "name,url,username,password,note\nBroken Address,bad host name,ada,pw-one,\n";
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = core
        .preview_import("chrome-csv", export.as_bytes())
        .expect("preview");
    assert_eq!(preview.invalid_urls, 1);
    assert_eq!(preview.fidelity.logins.malformed, 1);

    let export = "folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp\n,0,login,Broken Code,,,0,https://broken.example.test,ada,pw-two,!!\n";
    let preview = core
        .preview_import("bitwarden-csv", export.as_bytes())
        .expect("preview");
    assert_eq!(preview.invalid_totp, 1);
    let token = preview.token;
    core.commit_import(&token, false).expect("committed");
    assert_eq!(login_named(&core, "Broken Code").totp, None);
}

#[test]
fn the_preview_counts_duplicates_against_the_vault_and_inside_the_file() {
    let directory = TestDir::new();
    let mut core = core_with(&directory, |payload| {
        let mut same = existing_login(
            "Contoso Portal",
            "https://login.contoso.test",
            "qa@example.test",
            "fictional-chrome-value",
        );
        same.notes = Some("Test fixture".to_string());
        payload.entries.push(same);
        payload.entries.push(existing_login(
            "Other Name",
            "example.test",
            "user-two",
            "a-different-password",
        ));
    });
    let preview = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview");
    assert_eq!(preview.exact_duplicates, 1);
    assert_eq!(preview.account_conflicts, 1);
    assert_eq!(preview.duplicate_entries, 0);

    let doubled = format!(
        "{CHROME_CSV}{}",
        CHROME_CSV.split_once('\n').expect("header").1
    );
    let preview = core
        .preview_import("chrome-csv", doubled.as_bytes())
        .expect("preview");
    assert_eq!(preview.total_entries, 4);
    assert_eq!(preview.duplicate_entries, 2);
}

#[test]
fn the_preview_carries_counts_and_a_token_and_no_item_content() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview");
    let shown = format!("{preview:?}");
    for needle in MIXED_NEEDLES {
        assert!(!shown.contains(needle), "the preview shows {needle}");
    }
    assert!(!preview.token.is_empty());
    assert!(preview.token.len() <= 32);
    for needle in MIXED_NEEDLES {
        assert!(!preview.token.contains(needle));
    }
}

#[test]
fn a_preview_changes_nothing_in_the_vault_or_the_session() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let before_file = std::fs::read(directory.path("vault.sesame")).expect("vault bytes");
    let epoch = core.epoch();
    core.preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview");
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("vault bytes"),
        before_file
    );
    assert_eq!(core.epoch(), epoch);
    assert_eq!(item_count(&core), 0);
    assert!(core.items(None).expect("items").is_empty());
    assert_eq!(directory.file_count(), 1);
}

#[test]
fn two_previews_of_the_same_file_get_different_tokens() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let first = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview")
        .token;
    let second = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview")
        .token;
    assert_ne!(first, second);
}
