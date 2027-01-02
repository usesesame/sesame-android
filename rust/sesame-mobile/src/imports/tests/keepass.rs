use super::*;
use crate::error::MobileError;
use crate::imports::{ImportPreview, MAX_IMPORT_BYTES};

const PASSWORD: &[u8] = b"open sesame demo";
const EVERYTHING: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/everything.kdbx");
const TWOFISH: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/twofish.kdbx");
const OLDER_FORMAT: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/older-format.kdbx");

fn previewed(core: &mut SessionCore) -> ImportPreview {
    core.preview_keepass_import(EVERYTHING, PASSWORD)
        .expect("preview")
}

fn imported_again(core: &mut SessionCore) -> (u32, u32) {
    let token = previewed(core).token;
    let result = core.commit_import(&token, true).expect("import");
    (result.imported_entries, result.imported_documents)
}

fn change_saved(core: &mut SessionCore, change: impl FnOnce(&mut VaultPayload)) {
    let mut payload = payload_of(core);
    change(&mut payload);
    core.commit(payload).expect("changed vault");
}

fn import_copies(directory: &TestDir) -> Vec<(String, Vec<u8>)> {
    let Ok(files) = std::fs::read_dir(directory.path("backups")) else {
        return Vec::new();
    };
    let mut copies: Vec<_> = files
        .map(|file| {
            let file = file.expect("backup");
            (
                file.file_name().to_string_lossy().into_owned(),
                std::fs::read(file.path()).expect("backup bytes"),
            )
        })
        .collect();
    copies.sort();
    copies
}

#[test]
fn a_keepassxc_database_brings_passkeys_hidden_fields_and_attached_files() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let preview = previewed(&mut core);
    assert_eq!((preview.total_entries, preview.documents), (5, 2));
    assert_eq!(preview.passkeys_not_imported, 1);
    assert_eq!(preview.codes_kept_hidden, 1);
    assert_eq!(
        (preview.already_saved, preview.documents_already_saved),
        (0, 0)
    );

    let result = core.commit_import(&preview.token, true).expect("import");
    assert_eq!((result.imported_entries, result.imported_documents), (5, 2));
    core.lock();

    let core = reopened(&directory);
    let harbor = login_named(&core, "Harbor");
    assert_eq!(harbor.passkeys.len(), 1);
    assert!(login_named(&core, "Quay").passkeys.is_empty());
    assert!(harbor
        .custom_fields
        .iter()
        .any(|field| field.kind == "secret" && !field.value.is_empty()));
    let payload = payload_of(&core);
    assert!(payload.documents.iter().all(|document| {
        document
            .attachments
            .iter()
            .all(|file| !file.data.is_empty())
            && payload
                .entries
                .iter()
                .any(|entry| entry.folder_id == document.folder_id)
    }));
}

#[test]
fn a_database_sesame_cannot_open_says_why_and_changes_nothing() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let saved = std::fs::read(directory.path("vault.sesame")).expect("vault bytes");
    let too_large = vec![0; MAX_IMPORT_BYTES + 1];
    for (database, password, expected) in [
        (EVERYTHING, &b"fictional guess"[..], "key file"),
        (TWOFISH, PASSWORD, "choose AES or ChaCha20"),
        (OLDER_FORMAT, PASSWORD, "choose KDBX 4"),
        (
            CHROME_CSV.as_bytes(),
            PASSWORD,
            "isn't a KeePassXC database",
        ),
        (&[], PASSWORD, "isn't a KeePassXC database"),
        (&too_large, PASSWORD, "too large"),
        (EVERYTHING, b"", "not valid"),
    ] {
        let token = previewed(&mut core).token;
        let error = core
            .preview_keepass_import(database, password)
            .expect_err("a refused database");
        assert!(error.to_string().contains(expected), "{error}");
        assert_eq!(
            error == MobileError::KeepassWrongPassword,
            expected == "key file"
        );
        assert_eq!(
            core.commit_import(&token, true).err(),
            Some(MobileError::ImportStale)
        );
    }
    for length in [EVERYTHING.len() / 3, EVERYTHING.len() - 1] {
        assert!(core
            .preview_keepass_import(&EVERYTHING[..length], PASSWORD)
            .is_err());
    }
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("vault bytes"),
        saved
    );
}

#[test]
fn a_locked_vault_refuses_a_database_before_trying_its_password() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    core.lock();
    for password in [PASSWORD, b"fictional guess"] {
        assert_eq!(
            core.preview_keepass_import(EVERYTHING, password).err(),
            Some(MobileError::Locked)
        );
    }
}

#[test]
fn importing_a_database_again_adds_only_what_changed() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    assert_eq!(imported_again(&mut core), (5, 2));
    assert_eq!(imported_again(&mut core), (0, 0));

    change_saved(&mut core, |payload| {
        for entry in &mut payload.entries {
            match entry.title.as_str() {
                "Harbor" => entry.tags.clear(),
                "Steam" => entry.folder_id = None,
                "Quay" => entry.tags.push("added in Sesame".to_string()),
                _ => {}
            }
        }
        for document in &mut payload.documents {
            document.folder_id = None;
        }
        payload.documents[0].attachments[0].data = b"Fictional other contents".to_vec();
    });
    let (logins, documents) = imported_again(&mut core);
    assert_eq!(logins, 2);
    assert!(documents > 0);
    assert_eq!(imported_again(&mut core), (0, 0));
}

#[test]
fn a_login_saved_without_its_passkey_is_not_skipped() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    assert_eq!(imported_again(&mut core), (5, 2));
    change_saved(&mut core, |payload| {
        for entry in &mut payload.entries {
            entry.passkeys.clear();
        }
    });
    assert_eq!(imported_again(&mut core), (1, 0));
}

#[test]
fn the_preview_never_confirms_a_guessed_password() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    imported_again(&mut core);
    let same = previewed(&mut core);
    assert_eq!((same.already_saved, same.documents_already_saved), (5, 2));

    change_saved(&mut core, |payload| {
        for entry in &mut payload.entries {
            entry.password = "fictional other password".to_string();
        }
    });
    let other = previewed(&mut core);
    assert_eq!((other.already_saved, other.documents_already_saved), (5, 2));
}

#[test]
fn a_damaged_vault_file_stops_an_import_and_keeps_every_backup() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    imported_again(&mut core);
    let copies = import_copies(&directory);
    assert_eq!(copies.len(), 1);
    for damaged in [&b""[..], b"{\"half\":"] {
        let token = previewed(&mut core).token;
        std::fs::write(directory.path("vault.sesame"), damaged).expect("damaged vault file");
        assert_eq!(
            core.commit_import(&token, false).err(),
            Some(MobileError::ImportVaultDamaged)
        );
        assert_eq!(import_copies(&directory), copies);
    }
}
