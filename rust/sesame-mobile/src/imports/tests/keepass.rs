use std::sync::Arc;

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;

use super::*;
use crate::error::MobileError;
use crate::imports::{
    can_sign_on_the_desktop, read_keepass_database, ImportPreview, MAX_IMPORT_BYTES,
};
use crate::session::{VaultSession, BEFORE_LOCK};

const PASSWORD: &[u8] = b"open sesame demo";
const EVERYTHING: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/everything.kdbx");
const TWOFISH: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/twofish.kdbx");
const OLDER_FORMAT: &[u8] =
    include_bytes!("../../../tests/fixtures/imports/keepassxc-2.7.6/older-format.kdbx");

fn preview(
    core: &mut SessionCore,
    database: &[u8],
    password: &[u8],
) -> Result<ImportPreview, MobileError> {
    core.start_import()?;
    let parsed = read_keepass_database(database, password)?;
    core.hold_import(parsed)
}

fn previewed(core: &mut SessionCore) -> ImportPreview {
    preview(core, EVERYTHING, PASSWORD).expect("preview")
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
        let error = preview(&mut core, database, password).expect_err("a refused database");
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
        assert!(preview(&mut core, &EVERYTHING[..length], PASSWORD).is_err());
    }
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("vault bytes"),
        saved
    );
}

#[test]
fn a_locked_vault_refuses_a_database_before_trying_its_password() {
    let directory = TestDir::new();
    let session = VaultSession::from_core(empty_core(&directory));
    session.lock();
    for password in [PASSWORD, b"fictional guess"] {
        assert_eq!(
            session
                .preview_keepass_import(EVERYTHING.to_vec(), password.to_vec())
                .err(),
            Some(MobileError::Locked)
        );
    }
}

#[test]
fn the_vault_can_be_used_and_locked_while_a_database_opens() {
    let directory = TestDir::new();
    let session = VaultSession::from_core(empty_core(&directory));
    let held = Arc::clone(&session);
    let mut locks = 0;
    BEFORE_LOCK.with(|slot| {
        *slot.borrow_mut() = Some(Box::new(move || {
            locks += 1;
            if locks == 2 {
                held.lock();
            }
        }));
    });
    let shown = session.preview_keepass_import(EVERYTHING.to_vec(), PASSWORD.to_vec());
    BEFORE_LOCK.with(|slot| *slot.borrow_mut() = None);
    assert_eq!(shown.err(), Some(MobileError::Locked));
    assert!(session
        .with_core(|core| Ok(core.pending_import.is_none()))
        .expect("session"));
}

fn refusal_with(settings: &[(&[u8], u64)]) -> String {
    let mut database = EVERYTHING.to_vec();
    for (name, value) in settings {
        let start = name.len()
            + database
                .windows(name.len())
                .position(|window| window == *name)
                .expect("setting");
        database[start..start + 8].copy_from_slice(&value.to_le_bytes());
    }
    read_keepass_database(&database, PASSWORD)
        .err()
        .expect("changed settings are never accepted")
        .to_string()
}

#[test]
fn a_database_that_is_too_much_for_a_phone_says_what_to_lower() {
    let memory = b"M\x08\0\0\0";
    let rounds = b"I\x08\0\0\0";
    let mib = 1024 * 1024;
    assert!(refusal_with(&[(memory, 257 * mib)]).contains("lower the memory usage"));
    assert!(
        refusal_with(&[(memory, 64 * mib), (rounds, 257)]).contains("lower the decryption time")
    );
    for accepted in [(64 * mib, 256), (256 * mib, 64)] {
        let message = refusal_with(&[(memory, accepted.0), (rounds, accepted.1)]);
        assert!(!message.contains("lower the"), "{message}");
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

#[test]
fn a_damaged_passkey_is_left_out() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    imported_again(&mut core);
    let passkey = login_named(&core, "Harbor").passkeys.remove(0);
    assert!(can_sign_on_the_desktop(&passkey));
    let key = URL_SAFE_NO_PAD
        .decode(&passkey.private_key)
        .expect("passkey");
    let last = key.len() - 1;
    for damaged in [
        key[..last].to_vec(),
        [&key[..], &[0]].concat(),
        [&key[..40], &key[41..]].concat(),
        key[..28].to_vec(),
        Vec::new(),
    ] {
        let mut changed = passkey.clone();
        changed.private_key = URL_SAFE_NO_PAD.encode(&damaged);
        assert!(!can_sign_on_the_desktop(&changed), "{damaged:?}");
    }
}
