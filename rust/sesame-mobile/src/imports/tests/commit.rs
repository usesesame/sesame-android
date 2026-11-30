use super::*;
use crate::error::MobileError;
use crate::search::ItemKind;
use sesame_core::types::VaultEntry;

fn existing(id: &str, title: &str, url: &str, username: &str, password: &str) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = id.to_string();
    entry.title = title.to_string();
    entry.url = url.to_string();
    entry.username = username.to_string();
    entry.password = password.to_string();
    entry.revision = 1;
    entry
}

#[test]
fn a_commit_adds_every_previewed_item_and_reports_the_counts() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview");
    let result = core.commit_import(&preview.token, true).expect("committed");
    assert_eq!(result.imported_entries, preview.total_entries);
    assert_eq!(result.imported_secure_notes, preview.secure_notes);
    assert_eq!(result.imported_cards, preview.cards);
    assert_eq!(result.imported_identities, preview.identities);
    assert_eq!(result.imported_ssh_keys, preview.ssh_keys);
    assert_eq!(result.skipped_exact_duplicates, 0);

    let payload = payload_of(&core);
    assert_eq!(payload.entries.len(), 1);
    assert_eq!(payload.secure_notes.len(), 1);
    assert_eq!(payload.cards.len(), 1);
    assert_eq!(payload.identities.len(), 1);
    assert_eq!(payload.ssh_keys.len(), 1);
    let login = &payload.entries[0];
    assert_eq!(login.title, "Mixed Login");
    assert_eq!(login.username, "mixed.user@example.test");
    assert_eq!(login.password, "mixed-login-password");
    assert_eq!(login.totp.as_deref(), Some("JBSWY3DPEHPK3PXP"));
    assert_eq!(login.import_source.as_deref(), Some("bitwarden-json"));
    assert!(login.legacy_fields.is_empty());
    assert_eq!(login.custom_fields.len(), 1);
    assert_eq!(payload.cards[0].number, "4111111111111111");
    assert_eq!(payload.ssh_keys[0].private_key, "mixed-private-key-body");
    assert_eq!(payload.secure_notes[0].content, "mixed-note-body");
    assert_eq!(payload.identities[0].email, "marlow@example.test");
}

#[test]
fn the_import_is_one_commit_that_advances_the_epoch_once() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    let epoch = core.epoch();
    core.commit_import(&token, true).expect("committed");
    assert_eq!(core.epoch(), epoch + 1);
}

#[test]
fn the_imported_items_are_on_disk_after_reopening_the_file() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    core.commit_import(&token, true).expect("committed");
    core.lock();

    let reopened = reopened(&directory);
    let payload = payload_of(&reopened);
    assert_eq!(item_count(&reopened), 5);
    assert_eq!(
        login_named(&reopened, "Mixed Login").password,
        "mixed-login-password"
    );
    assert_eq!(payload.cards[0].security_code, "321");
    assert!(payload
        .folders
        .iter()
        .any(|folder| folder.name == "Harbor Desk"));
}

#[test]
fn imported_items_show_up_in_lists_and_search_straight_away() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    core.commit_import(&token, true).expect("committed");
    assert_eq!(core.items(None).expect("items").len(), 5);
    let found = core.search("mixed card", None, 10).expect("search");
    assert_eq!(found.len(), 1);
    assert_eq!(found[0].kind, ItemKind::Card);
    assert_eq!(core.items(Some(ItemKind::SshKey)).expect("items").len(), 1);
}

#[test]
fn an_imported_login_gets_a_folder_and_a_known_folder_is_reused_by_name() {
    let directory = TestDir::new();
    let mut core = core_with(&directory, |payload| {
        payload.folders.push(sesame_core::types::Folder {
            id: "kept-folder".to_string(),
            name: "harbor desk".to_string(),
        });
    });
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    core.commit_import(&token, true).expect("committed");
    let payload = payload_of(&core);
    assert_eq!(payload.folders.len(), 1);
    assert_eq!(payload.entries[0].folder_id.as_deref(), Some("kept-folder"));
    assert!(payload.entries[0].folder.is_empty());
}

#[test]
fn skipping_exact_duplicates_leaves_them_out_and_counts_them() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let first = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview");
    core.commit_import(&first.token, true)
        .expect("first import");
    assert_eq!(item_count(&core), 2);

    let second = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview");
    assert_eq!(second.exact_duplicates, 2);
    let result = core
        .commit_import(&second.token, true)
        .expect("second import");
    assert_eq!(result.imported_entries, 0);
    assert_eq!(result.skipped_exact_duplicates, 2);
    assert_eq!(item_count(&core), 2);
}

#[test]
fn keeping_exact_duplicates_adds_them_again() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    for _ in 0..2 {
        let token = core
            .preview_import("chrome-csv", CHROME_CSV.as_bytes())
            .expect("preview")
            .token;
        let result = core.commit_import(&token, false).expect("import");
        assert_eq!(result.imported_entries, 2);
        assert_eq!(result.skipped_exact_duplicates, 0);
    }
    assert_eq!(item_count(&core), 4);
}

#[test]
fn a_login_with_the_same_account_but_other_details_is_imported_beside_the_old_one() {
    let directory = TestDir::new();
    let mut core = core_with(&directory, |payload| {
        payload.entries.push(existing(
            "old-contoso",
            "Contoso Portal",
            "https://login.contoso.test",
            "qa@example.test",
            "an-older-password",
        ));
    });
    let preview = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview");
    assert_eq!(preview.account_conflicts, 1);
    let result = core.commit_import(&preview.token, true).expect("committed");
    assert_eq!(result.imported_entries, 2);
    assert_eq!(result.skipped_exact_duplicates, 0);
    let payload = payload_of(&core);
    assert_eq!(payload.entries.len(), 3);
    let old = payload
        .entries
        .iter()
        .find(|entry| entry.id == "old-contoso")
        .expect("old login");
    assert_eq!(old.password, "an-older-password");
    assert_eq!(old.revision, 1);
}

#[test]
fn existing_items_are_never_changed_by_an_import() {
    let directory = TestDir::new();
    let mut core = core_with(&directory, |payload| {
        payload.entries.push(existing(
            "keep",
            "Keep Me",
            "https://keep.example.test",
            "keeper",
            "keep-password",
        ));
    });
    let before = login_named(&core, "Keep Me");
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    core.commit_import(&token, true).expect("committed");
    let after = login_named(&core, "Keep Me");
    assert_eq!(after.revision, before.revision);
    assert_eq!(after.password, before.password);
    assert_eq!(after.updated_at, before.updated_at);
}

#[test]
fn a_failed_write_leaves_the_vault_as_it_was_and_drops_the_pending_import() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = core
        .preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview")
        .token;
    std::fs::create_dir(directory.path("vault.sesame.prev")).expect("blocking directory");
    let before = std::fs::read(directory.path("vault.sesame")).expect("vault bytes");
    let epoch = core.epoch();
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::StorageFailed)
    );
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("vault bytes"),
        before
    );
    assert_eq!(core.epoch(), epoch);
    assert_eq!(item_count(&core), 0);
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::ImportStale)
    );
}

#[test]
fn an_import_keeps_a_safety_copy_of_the_vault_before_it() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let path = core.vault_ref().expect("vault").path.clone();
    let before = std::fs::read(&path).expect("before");
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    let result = core.commit_import(&token, true).expect("committed");
    let copy = path
        .parent()
        .expect("folder")
        .join("backups")
        .join(&result.safety_copy);
    assert!(result.safety_copy.starts_with("sesame-before-import-"));
    assert_eq!(std::fs::read(copy).expect("safety copy"), before);
    let listed = core.safety_copies().expect("copies");
    assert_eq!(listed.len(), 1);
    assert_eq!(listed[0].reason, "import");
}

#[test]
fn a_failed_safety_copy_stops_the_import_before_any_change() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let path = core.vault_ref().expect("vault").path.clone();
    std::fs::write(
        path.parent().expect("folder").join("backups"),
        b"blocking file",
    )
    .expect("blocker");
    let before = std::fs::read(&path).expect("before");
    let token = core
        .preview_import("bitwarden-json", MIXED_EXPORT.as_bytes())
        .expect("preview")
        .token;
    assert!(matches!(
        core.commit_import(&token, true),
        Err(MobileError::StorageFailed)
    ));
    assert_eq!(std::fs::read(&path).expect("after"), before);
    assert!(core.items(None).expect("items").is_empty());
}
