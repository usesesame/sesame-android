#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod common;

#[cfg(not(all(target_os = "linux", target_env = "gnu")))]
#[test]
fn the_residue_watcher_needs_linux_with_glibc() {
    panic!("the freed block watcher interposes glibc free and runs only on Linux with glibc, so this suite cannot check for residue on this host");
}

#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod residue {
    use std::path::PathBuf;
    use std::sync::Arc;

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched};
    use sesame_mobile::fixtures::{build_fixture_vault, fixture_login_id, FIXTURE_PASSWORD};
    use sesame_mobile::*;
    use uniffi::{Handle, RustBuffer, RustCallStatus, RustCallStatusCode};

    const PASSWORD_NEEDLE: &[u8] = b"fictional-write-needle-password-71";
    const BACKUP_NEEDLE: &[u8] = b"fictional-write-needle-backup-83";
    const TOTP_NEEDLE: &[u8] = b"NEEDLEWRITESEED2";
    const CARD_NEEDLE: &[u8] = b"fictional-write-needle-card-93";
    const CODE_NEEDLE: &[u8] = b"fictional-write-needle-code-04";

    unsafe extern "C" {
        fn uniffi_sesame_mobile_fn_method_vaultsession_save_item(
            handle: Handle,
            draft: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_clone_vaultsession(
            handle: Handle,
            status: &mut RustCallStatus,
        ) -> Handle;
        fn uniffi_sesame_mobile_fn_free_vaultsession(handle: Handle, status: &mut RustCallStatus);
        fn uniffi_sesame_mobile_fn_constructor_vaultsession_unlock(
            path: RustBuffer,
            master_password: RustBuffer,
            status: &mut RustCallStatus,
        ) -> Handle;
    }

    struct Directory(PathBuf);

    impl Directory {
        fn new() -> Self {
            let path = std::env::temp_dir().join(format!(
                "sesame-mobile-write-wipe-{}-{}",
                std::process::id(),
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map_or(0, |elapsed| elapsed.as_nanos())
            ));
            std::fs::create_dir_all(&path).expect("test directory");
            Self(path)
        }

        fn vault(&self) -> String {
            self.0.join("vault.sesame").to_string_lossy().into_owned()
        }
    }

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn all_needles() -> [&'static [u8]; 5] {
        [
            PASSWORD_NEEDLE,
            BACKUP_NEEDLE,
            TOTP_NEEDLE,
            CARD_NEEDLE,
            CODE_NEEDLE,
        ]
    }

    fn opened(directory: &Directory) -> Arc<VaultSession> {
        build_fixture_vault(std::path::Path::new(&directory.vault()), 2).expect("fixture vault");
        VaultSession::unlock(directory.vault(), FIXTURE_PASSWORD.as_bytes().to_vec())
            .expect("unlocked session")
    }

    fn secret(key: &str, value: &[u8]) -> DraftSecret {
        DraftSecret {
            key: key.to_string(),
            value: Some(value.to_vec()),
        }
    }

    fn login_edit(revision: u32) -> ItemDraft {
        ItemDraft {
            id: Some(fixture_login_id(1)),
            kind: ItemKind::Login,
            expected_revision: Some(revision),
            title: "Edited login".to_string(),
            folder_id: None,
            tags: Vec::new(),
            fields: vec![DraftField {
                key: "username".to_string(),
                value: "river".to_string(),
            }],
            secrets: vec![
                secret("password", PASSWORD_NEEDLE),
                secret("backupCodes", BACKUP_NEEDLE),
            ],
            totp: Some(TOTP_NEEDLE.to_vec()),
        }
    }

    fn card_create() -> ItemDraft {
        ItemDraft {
            id: None,
            kind: ItemKind::Card,
            expected_revision: None,
            title: "Spend card".to_string(),
            folder_id: None,
            tags: Vec::new(),
            fields: Vec::new(),
            secrets: vec![
                secret("number", CARD_NEEDLE),
                secret("securityCode", b"123"),
            ],
            totp: None,
        }
    }

    #[test]
    fn the_detector_flags_an_unwiped_block() {
        let _serial = one_test_at_a_time();
        let (_, saw) = watched(&[CARD_NEEDLE], || release_unwiped_copy(CARD_NEEDLE));
        assert!(saw);
    }

    #[test]
    fn saving_an_item_leaves_no_secret_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);
        let draft = login_edit(1);
        let (result, saw) = watched(&all_needles(), || session.save_item(draft));
        assert!(result.is_ok(), "{:?}", result.err());
        assert!(!saw, "a login save left a secret in a freed block");

        let draft = card_create();
        let (result, saw) = watched(&all_needles(), || session.save_item(draft));
        assert!(result.is_ok());
        assert!(!saw, "a card save left a secret in a freed block");
    }

    #[test]
    fn every_refused_save_leaves_no_secret_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);

        let mut blank_title = login_edit(1);
        blank_title.title = String::new();
        let mut stale = login_edit(9);
        stale.expected_revision = Some(9);
        let mut taken = login_edit(1);
        taken.expected_revision = None;
        let mut not_utf8 = card_create();
        let mut broken = CARD_NEEDLE.to_vec();
        broken.push(0xff);
        not_utf8.secrets = vec![DraftSecret {
            key: "number".to_string(),
            value: Some(broken),
        }];
        let mut unknown_slot = card_create();
        unknown_slot.secrets.push(secret("bogus", CODE_NEEDLE));
        let mut too_long = card_create();
        too_long.secrets = vec![secret("number", &CARD_NEEDLE.repeat(2))];
        let mut bad_totp = login_edit(1);
        bad_totp.totp = Some(CODE_NEEDLE.to_vec());
        let mut totp_on_card = card_create();
        totp_on_card.totp = Some(TOTP_NEEDLE.to_vec());

        let drafts = vec![
            blank_title,
            stale,
            taken,
            not_utf8,
            unknown_slot,
            too_long,
            bad_totp,
            totp_on_card,
        ];
        for draft in drafts {
            let (result, saw) = watched(&all_needles(), || session.save_item(draft));
            assert!(result.is_err());
            assert!(!saw, "a refused save left a secret in a freed block");
        }
    }

    #[test]
    fn a_save_on_a_locked_session_or_a_failed_write_leaves_no_secret_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);

        std::fs::create_dir(directory.0.join("vault.sesame.prev"))
            .or_else(|_| {
                std::fs::remove_file(directory.0.join("vault.sesame.prev"))?;
                std::fs::create_dir(directory.0.join("vault.sesame.prev"))
            })
            .expect("blocking directory");
        let draft = login_edit(1);
        let (result, saw) = watched(&all_needles(), || session.save_item(draft));
        assert_eq!(result.err(), Some(MobileError::StorageFailed));
        assert!(!saw, "a failed write left a secret in a freed block");

        session.lock();
        let draft = login_edit(1);
        let (result, saw) = watched(&all_needles(), || session.save_item(draft));
        assert_eq!(result.err(), Some(MobileError::Locked));
        assert!(!saw, "a locked save left a secret in a freed block");
    }

    fn put_string(buffer: &mut Vec<u8>, text: &str) {
        buffer.extend_from_slice(&(text.len() as i32).to_be_bytes());
        buffer.extend_from_slice(text.as_bytes());
    }

    fn put_optional_string(buffer: &mut Vec<u8>, text: Option<&str>) {
        match text {
            Some(text) => {
                buffer.push(1);
                put_string(buffer, text);
            }
            None => buffer.push(0),
        }
    }

    fn put_bytes(buffer: &mut Vec<u8>, bytes: &[u8]) {
        buffer.extend_from_slice(&(bytes.len() as i32).to_be_bytes());
        buffer.extend_from_slice(bytes);
    }

    fn put_optional_bytes(buffer: &mut Vec<u8>, bytes: Option<&[u8]>) {
        match bytes {
            Some(bytes) => {
                buffer.push(1);
                put_bytes(buffer, bytes);
            }
            None => buffer.push(0),
        }
    }

    fn encoded_draft(
        id: Option<&str>,
        kind_code: i32,
        revision: Option<u32>,
        title: &str,
        secrets: &[(&str, Option<&[u8]>)],
        totp: Option<&[u8]>,
    ) -> Vec<u8> {
        let mut buffer = Vec::new();
        put_optional_string(&mut buffer, id);
        buffer.extend_from_slice(&kind_code.to_be_bytes());
        match revision {
            Some(revision) => {
                buffer.push(1);
                buffer.extend_from_slice(&revision.to_be_bytes());
            }
            None => buffer.push(0),
        }
        put_string(&mut buffer, title);
        put_optional_string(&mut buffer, None);
        buffer.extend_from_slice(&0_i32.to_be_bytes());
        buffer.extend_from_slice(&0_i32.to_be_bytes());
        buffer.extend_from_slice(&(secrets.len() as i32).to_be_bytes());
        for (key, value) in secrets {
            put_string(&mut buffer, key);
            put_optional_bytes(&mut buffer, *value);
        }
        put_optional_bytes(&mut buffer, totp);
        buffer
    }

    fn lowered(bytes: &[u8]) -> RustBuffer {
        let mut status = RustCallStatus::default();
        let buffer = ffi_sesame_mobile_rustbuffer_alloc(bytes.len() as u64, &mut status);
        assert_eq!(status.code, RustCallStatusCode::Success);
        unsafe {
            std::ptr::copy_nonoverlapping(
                bytes.as_ptr(),
                buffer.data_pointer().cast_mut(),
                bytes.len(),
            );
        }
        buffer
    }

    fn free_buffer(buffer: RustBuffer) -> Vec<u8> {
        let contents =
            unsafe { std::slice::from_raw_parts(buffer.data_pointer(), buffer.len()) }.to_vec();
        let mut status = RustCallStatus::default();
        unsafe { ffi_sesame_mobile_rustbuffer_free(buffer, &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
        contents
    }

    fn unlock_through_ffi(path: &str) -> Handle {
        let mut password = (FIXTURE_PASSWORD.len() as i32).to_be_bytes().to_vec();
        password.extend_from_slice(FIXTURE_PASSWORD.as_bytes());
        let mut status = RustCallStatus::default();
        let handle = unsafe {
            uniffi_sesame_mobile_fn_constructor_vaultsession_unlock(
                lowered(path.as_bytes()),
                lowered(&password),
                &mut status,
            )
        };
        assert_eq!(status.code, RustCallStatusCode::Success);
        handle
    }

    fn save_through_ffi(handle: &Handle, encoded: Vec<u8>) -> Result<Vec<u8>, ()> {
        let mut status = RustCallStatus::default();
        let copy =
            unsafe { uniffi_sesame_mobile_fn_clone_vaultsession(handle.clone(), &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
        let draft = lowered(&encoded);
        let mut status = RustCallStatus::default();
        let summary = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_save_item(copy, draft, &mut status)
        };
        if status.code == RustCallStatusCode::Success {
            Ok(free_buffer(summary))
        } else {
            free_buffer(std::mem::ManuallyDrop::into_inner(status.error_buf));
            Err(())
        }
    }

    #[test]
    fn saving_through_the_rustbuffer_path_leaves_no_secret_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        build_fixture_vault(std::path::Path::new(&directory.vault()), 2).expect("fixture vault");
        let handle = unlock_through_ffi(&directory.vault());

        let accepted = encoded_draft(
            Some(&fixture_login_id(1)),
            1,
            Some(1),
            "Edited login",
            &[
                ("password", Some(PASSWORD_NEEDLE)),
                ("backupCodes", Some(BACKUP_NEEDLE)),
            ],
            Some(TOTP_NEEDLE),
        );
        let (result, saw) = watched(&all_needles(), || save_through_ffi(&handle, accepted));
        assert!(result.is_ok());
        assert!(!saw, "an accepted save through RustBuffer left a secret");

        let refused = encoded_draft(
            Some(&fixture_login_id(1)),
            1,
            Some(1),
            "Stale login",
            &[("password", Some(PASSWORD_NEEDLE))],
            Some(TOTP_NEEDLE),
        );
        let (result, saw) = watched(&all_needles(), || save_through_ffi(&handle, refused));
        assert!(result.is_err());
        assert!(!saw, "a refused save through RustBuffer left a secret");

        let card = encoded_draft(
            None,
            4,
            None,
            "Spend card",
            &[("number", Some(CARD_NEEDLE)), ("securityCode", None)],
            None,
        );
        let (result, saw) = watched(&all_needles(), || save_through_ffi(&handle, card));
        assert!(result.is_ok());
        assert!(!saw, "a card save through RustBuffer left a secret");

        let mut status = RustCallStatus::default();
        unsafe { uniffi_sesame_mobile_fn_free_vaultsession(handle, &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
    }
}
