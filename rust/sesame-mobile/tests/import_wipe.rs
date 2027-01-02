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
    use sesame_mobile::fixtures::{build_fixture_vault, FIXTURE_PASSWORD};
    use sesame_mobile::*;
    use uniffi::{Handle, RustBuffer, RustCallStatus, RustCallStatusCode};

    const PASSWORD_NEEDLE: &[u8] = b"fictional-import-needle-password-62";
    const NOTE_NEEDLE: &[u8] = b"fictional-import-needle-note-17";
    const USER_NEEDLE: &[u8] = b"needle.import.user@example.test";
    const LIMIT: usize = 25 * 1024 * 1024;

    unsafe extern "C" {
        fn uniffi_sesame_mobile_fn_method_vaultsession_preview_import(
            handle: Handle,
            format: RustBuffer,
            content: RustBuffer,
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
                "sesame-mobile-import-wipe-{}-{}",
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

    fn needles() -> [&'static [u8]; 3] {
        [PASSWORD_NEEDLE, NOTE_NEEDLE, USER_NEEDLE]
    }

    fn opened(directory: &Directory) -> Arc<VaultSession> {
        build_fixture_vault(std::path::Path::new(&directory.vault()), 2).expect("fixture vault");
        VaultSession::unlock(directory.vault(), FIXTURE_PASSWORD.as_bytes().to_vec())
            .expect("unlocked session")
    }

    fn export() -> Vec<u8> {
        format!(
            "name,url,username,password,note\nNeedle Login,https://needle.example.test,{},{},{}\n",
            String::from_utf8_lossy(USER_NEEDLE),
            String::from_utf8_lossy(PASSWORD_NEEDLE),
            String::from_utf8_lossy(NOTE_NEEDLE),
        )
        .into_bytes()
    }

    #[test]
    fn the_detector_flags_an_unwiped_block() {
        let _serial = one_test_at_a_time();
        let (_, saw) = watched(&[PASSWORD_NEEDLE], || release_unwiped_copy(PASSWORD_NEEDLE));
        assert!(saw);
    }

    #[test]
    fn a_preview_and_a_commit_leave_no_export_content_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);

        let content = export();
        let (preview, saw) = watched(&needles(), || {
            session.preview_import("chrome-csv".to_string(), content)
        });
        let preview = preview.expect("preview");
        assert!(!saw, "a preview left export content in a freed block");

        let (result, saw) = watched(&needles(), || {
            session.commit_import(preview.token.clone(), true)
        });
        assert_eq!(result.expect("commit").imported_entries, 1);
        assert!(!saw, "a commit left export content in a freed block");

        let content = export();
        let (preview, saw) = watched(&needles(), || {
            session.preview_import("chrome-csv".to_string(), content)
        });
        let preview = preview.expect("second preview");
        assert!(!saw);
        let (result, saw) = watched(&needles(), || session.commit_import(preview.token, true));
        assert_eq!(result.expect("commit").skipped_exact_duplicates, 1);
        assert!(
            !saw,
            "a skipped commit left export content in a freed block"
        );
    }

    #[test]
    fn a_keepassxc_import_leaves_no_password_and_no_login_in_a_freed_block() {
        const DATABASE: &[u8] = include_bytes!("fixtures/imports/keepassxc-2.7.6/everything.kdbx");
        const DATABASE_PASSWORD: &[u8] = b"open sesame demo";
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);
        let needles = [DATABASE_PASSWORD, &b"fictional-harbor"[..]];

        let password = DATABASE_PASSWORD.to_vec();
        let (preview, saw) = watched(&needles, || {
            session.preview_keepass_import(DATABASE.to_vec(), password)
        });
        let preview = preview.expect("preview");
        assert!(!saw, "a preview left a secret in a freed block");
        let (result, saw) = watched(&needles, || session.commit_import(preview.token, true));
        assert_eq!(result.expect("commit").imported_entries, 5);
        assert!(!saw, "a commit left a secret in a freed block");

        let password = DATABASE_PASSWORD[1..].to_vec();
        let (result, saw) = watched(&[&DATABASE_PASSWORD[1..]], || {
            session.preview_keepass_import(DATABASE.to_vec(), password)
        });
        assert_eq!(result.err(), Some(MobileError::KeepassWrongPassword));
        assert!(!saw, "a refused password stayed in a freed block");
    }

    #[test]
    fn every_refused_preview_leaves_no_export_content_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);

        let mut not_text = export();
        not_text.push(0xff);
        let mut too_large = export();
        too_large.resize(LIMIT + 1, b' ');
        let cases: Vec<(&str, Vec<u8>, MobileError)> = vec![
            ("bitwarden-json", export(), MobileError::ImportParseFailed),
            ("aegis-json", export(), MobileError::ImportParseFailed),
            ("no-such-format", export(), MobileError::ImportUnknownFormat),
            ("chrome-csv", not_text, MobileError::ImportParseFailed),
            ("chrome-csv", too_large, MobileError::ImportTooLarge),
        ];
        for (format, content, expected) in cases {
            let (result, saw) = watched(&needles(), || {
                session.preview_import(format.to_string(), content)
            });
            assert_eq!(result.err(), Some(expected), "{format}");
            assert!(!saw, "a refused preview of {format} left export content");
        }
    }

    #[test]
    fn a_preview_on_a_locked_session_leaves_no_export_content_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);
        session.lock();
        let content = export();
        let (result, saw) = watched(&needles(), || {
            session.preview_import("chrome-csv".to_string(), content)
        });
        assert_eq!(result.err(), Some(MobileError::Locked));
        assert!(
            !saw,
            "a locked preview left export content in a freed block"
        );
    }

    #[test]
    fn dropping_a_pending_import_by_every_route_leaves_no_export_content_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);

        let content = export();
        session
            .preview_import("chrome-csv".to_string(), content)
            .expect("preview");
        let (_, saw) = watched(&needles(), || session.cancel_import());
        assert!(!saw, "cancelling left export content in a freed block");

        let content = export();
        session
            .preview_import("chrome-csv".to_string(), content)
            .expect("preview");
        let content = export();
        let (second, saw) = watched(&needles(), || {
            session.preview_import("chrome-csv".to_string(), content)
        });
        let second = second.expect("replacing preview");
        assert!(!saw, "replacing a pending import left export content");

        let (_, saw) = watched(&needles(), || {
            session.commit_import("not-the-token".to_string(), true)
        });
        assert!(!saw, "a stale commit left export content");
        assert_eq!(
            session.commit_import(second.token, true).err(),
            Some(MobileError::ImportStale)
        );

        let content = export();
        session
            .preview_import("chrome-csv".to_string(), content)
            .expect("preview");
        let (_, saw) = watched(&needles(), || session.lock());
        assert!(!saw, "locking left export content in a freed block");
    }

    #[test]
    fn a_failed_commit_leaves_no_export_content_in_a_freed_block() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let session = opened(&directory);
        let content = export();
        let preview = session
            .preview_import("chrome-csv".to_string(), content)
            .expect("preview");
        std::fs::create_dir(directory.0.join("vault.sesame.prev")).expect("blocking directory");
        let (result, saw) = watched(&needles(), || session.commit_import(preview.token, false));
        assert_eq!(result.err(), Some(MobileError::StorageFailed));
        assert!(!saw, "a failed commit left export content in a freed block");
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

    fn preview_through_ffi(handle: &Handle, format: &str, content: &[u8]) -> Result<Vec<u8>, ()> {
        let mut status = RustCallStatus::default();
        let copy =
            unsafe { uniffi_sesame_mobile_fn_clone_vaultsession(handle.clone(), &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
        let mut encoded = (content.len() as i32).to_be_bytes().to_vec();
        encoded.extend_from_slice(content);
        let format = lowered(format.as_bytes());
        let content = lowered(&encoded);
        let mut status = RustCallStatus::default();
        let preview = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_preview_import(
                copy,
                format,
                content,
                &mut status,
            )
        };
        if status.code == RustCallStatusCode::Success {
            Ok(free_buffer(preview))
        } else {
            free_buffer(std::mem::ManuallyDrop::into_inner(status.error_buf));
            Err(())
        }
    }

    #[test]
    fn previewing_through_the_rustbuffer_path_leaves_no_export_content_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        build_fixture_vault(std::path::Path::new(&directory.vault()), 2).expect("fixture vault");
        let handle = unlock_through_ffi(&directory.vault());

        let content = export();
        let (result, saw) = watched(&needles(), || {
            preview_through_ffi(&handle, "chrome-csv", &content)
        });
        assert!(result.is_ok());
        assert!(!saw, "a preview through RustBuffer left export content");

        let (result, saw) = watched(&needles(), || {
            preview_through_ffi(&handle, "aegis-json", &content)
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a refused preview through RustBuffer left export content"
        );

        let mut status = RustCallStatus::default();
        unsafe { uniffi_sesame_mobile_fn_free_vaultsession(handle, &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
    }
}
