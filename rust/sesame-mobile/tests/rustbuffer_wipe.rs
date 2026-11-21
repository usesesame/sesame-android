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
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched, watched_for_kits};
    use sesame_mobile::fixtures::{
        build_fixture_vault, fixture_login_id, FIXTURE_FIRST_PASSWORD, FIXTURE_FIRST_USERNAME,
        FIXTURE_PASSWORD,
    };
    use sesame_mobile::*;
    use uniffi::{Handle, RustBuffer, RustCallStatus, RustCallStatusCode};

    const DETECTOR_NEEDLE: &[u8] = b"fictional-detector-needle-77";
    const DETECTOR_ROUNDS: usize = 20_000;
    const WRONG_PASSWORD: &[u8] = b"fictional-wrong-needle-passphrase-51";
    const FILL_PACKAGE: &str = "test.sesame.filltarget";
    const FILL_CERT_DIGEST: &str =
        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    unsafe extern "C" {
        fn uniffi_sesame_mobile_fn_constructor_vaultsession_unlock(
            path: RustBuffer,
            master_password: RustBuffer,
            status: &mut RustCallStatus,
        ) -> Handle;
        fn uniffi_sesame_mobile_fn_func_import_vault(
            source: RustBuffer,
            master_password: RustBuffer,
            destination: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_method_vaultsession_begin_release(
            handle: Handle,
            item_id: RustBuffer,
            target: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_method_vaultsession_redeem(
            handle: Handle,
            ticket: RustBuffer,
            target: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_method_vaultsession_grant_presence(
            handle: Handle,
            master_password: RustBuffer,
            status: &mut RustCallStatus,
        );
        fn uniffi_sesame_mobile_fn_method_vaultsession_reveal_field(
            handle: Handle,
            id: RustBuffer,
            kind: RustBuffer,
            key: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_func_create_vault(
            destination: RustBuffer,
            vault_name: RustBuffer,
            master_password: RustBuffer,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_method_vaultsession_resume_recovery_setup(
            handle: Handle,
            status: &mut RustCallStatus,
        ) -> RustBuffer;
        fn uniffi_sesame_mobile_fn_method_vaultsession_complete_recovery_setup(
            handle: Handle,
            kit: RustBuffer,
            status: &mut RustCallStatus,
        );
        fn uniffi_sesame_mobile_fn_method_vaultsession_lock(
            handle: Handle,
            status: &mut RustCallStatus,
        );
        fn uniffi_sesame_mobile_fn_clone_vaultsession(
            handle: Handle,
            status: &mut RustCallStatus,
        ) -> Handle;
        fn uniffi_sesame_mobile_fn_free_vaultsession(handle: Handle, status: &mut RustCallStatus);
    }

    struct Directory(PathBuf);

    impl Directory {
        fn new() -> Self {
            let path = std::env::temp_dir().join(format!(
                "sesame-mobile-rustbuffer-{}-{}",
                std::process::id(),
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map_or(0, |elapsed| elapsed.as_nanos())
            ));
            std::fs::create_dir_all(&path).expect("test directory");
            Self(path)
        }

        fn path_text(&self, name: &str) -> String {
            self.0.join(name).to_string_lossy().into_owned()
        }
    }

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn lowered(bytes: &[u8]) -> RustBuffer {
        let mut status = RustCallStatus::default();
        let buffer = ffi_sesame_mobile_rustbuffer_alloc(bytes.len() as u64, &mut status);
        assert_eq!(status.code, RustCallStatusCode::Success);
        assert_eq!(buffer.len(), bytes.len());
        unsafe {
            std::ptr::copy_nonoverlapping(
                bytes.as_ptr(),
                buffer.data_pointer().cast_mut(),
                bytes.len(),
            );
        }
        buffer
    }

    fn lowered_string(text: &str) -> RustBuffer {
        lowered(text.as_bytes())
    }

    fn lowered_byte_array(bytes: &[u8]) -> RustBuffer {
        let mut encoded = (bytes.len() as i32).to_be_bytes().to_vec();
        encoded.extend_from_slice(bytes);
        lowered(&encoded)
    }

    fn lowered_fill_target() -> RustBuffer {
        let mut encoded = Vec::new();
        encoded.extend_from_slice(&(FILL_PACKAGE.len() as i32).to_be_bytes());
        encoded.extend_from_slice(FILL_PACKAGE.as_bytes());
        encoded.extend_from_slice(&1_i32.to_be_bytes());
        encoded.extend_from_slice(&(FILL_CERT_DIGEST.len() as i32).to_be_bytes());
        encoded.extend_from_slice(FILL_CERT_DIGEST.as_bytes());
        encoded.push(0);
        lowered(&encoded)
    }

    fn contents_and_free(buffer: RustBuffer) -> Vec<u8> {
        let contents =
            unsafe { std::slice::from_raw_parts(buffer.data_pointer(), buffer.len()) }.to_vec();
        let mut status = RustCallStatus::default();
        unsafe { ffi_sesame_mobile_rustbuffer_free(buffer, &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
        contents
    }

    fn unlock_lowered(path: &str, lowered_password: RustBuffer) -> Result<Handle, ()> {
        let mut status = RustCallStatus::default();
        let handle = unsafe {
            uniffi_sesame_mobile_fn_constructor_vaultsession_unlock(
                lowered_string(path),
                lowered_password,
                &mut status,
            )
        };
        finish(status, handle)
    }

    fn unlock_through_ffi(path: &str, password: &[u8]) -> Result<Handle, ()> {
        unlock_lowered(path, lowered_byte_array(password))
    }

    fn finish<T>(status: RustCallStatus, value: T) -> Result<T, ()> {
        if status.code == RustCallStatusCode::Success {
            Ok(value)
        } else {
            contents_and_free(std::mem::ManuallyDrop::into_inner(status.error_buf));
            Err(())
        }
    }

    fn import_through_ffi(source: &[u8], password: &[u8], destination: &str) -> Result<(), ()> {
        let mut status = RustCallStatus::default();
        let result = unsafe {
            uniffi_sesame_mobile_fn_func_import_vault(
                lowered_byte_array(source),
                lowered_byte_array(password),
                lowered_string(destination),
                &mut status,
            )
        };
        let lifted = finish(status, result)?;
        contents_and_free(lifted);
        Ok(())
    }

    fn begin_release_through_ffi(handle: &Handle, item_id: &str) -> String {
        let mut status = RustCallStatus::default();
        let ticket = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_begin_release(
                cloned(handle),
                lowered_string(item_id),
                lowered_fill_target(),
                &mut status,
            )
        };
        let ticket = finish(status, ticket).expect("begin release");
        String::from_utf8(contents_and_free(ticket)).expect("ticket text")
    }

    fn redeem_through_ffi(handle: &Handle, ticket: &str) -> Vec<u8> {
        let mut status = RustCallStatus::default();
        let released = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_redeem(
                cloned(handle),
                lowered_string(ticket),
                lowered_fill_target(),
                &mut status,
            )
        };
        let released = finish(status, released).expect("redeem");
        contents_and_free(released)
    }

    fn grant_presence_through_ffi(handle: &Handle, password: &[u8]) -> Result<(), ()> {
        let mut status = RustCallStatus::default();
        unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_grant_presence(
                cloned(handle),
                lowered_byte_array(password),
                &mut status,
            )
        };
        finish(status, ())
    }

    fn reveal_through_ffi(handle: &Handle, item_id: &str, key: &str) -> Result<Vec<u8>, ()> {
        const LOGIN_KIND: i32 = 1;
        let mut status = RustCallStatus::default();
        let revealed = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_reveal_field(
                cloned(handle),
                lowered_string(item_id),
                lowered(&LOGIN_KIND.to_be_bytes()),
                lowered_string(key),
                &mut status,
            )
        };
        let revealed = finish(status, revealed)?;
        let encoded = contents_and_free(revealed);
        let length = i32::from_be_bytes(encoded[..4].try_into().expect("length")) as usize;
        Ok(encoded[4..4 + length].to_vec())
    }

    fn create_through_ffi(
        path: &str,
        name: &str,
        password: &[u8],
    ) -> Result<(Handle, Vec<u8>), ()> {
        let mut status = RustCallStatus::default();
        let created = unsafe {
            uniffi_sesame_mobile_fn_func_create_vault(
                lowered_string(path),
                lowered_string(name),
                lowered_byte_array(password),
                &mut status,
            )
        };
        let created = finish(status, created)?;
        let encoded = contents_and_free(created);
        let raw = u64::from_be_bytes(encoded[..8].try_into().expect("handle"));
        let length = i32::from_be_bytes(encoded[8..12].try_into().expect("length")) as usize;
        Ok((
            Handle::from_raw_unchecked(raw),
            encoded[12..12 + length].to_vec(),
        ))
    }

    fn resume_through_ffi(handle: &Handle) -> Result<Vec<u8>, ()> {
        let mut status = RustCallStatus::default();
        let resumed = unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_resume_recovery_setup(
                cloned(handle),
                &mut status,
            )
        };
        let resumed = finish(status, resumed)?;
        let encoded = contents_and_free(resumed);
        let length = i32::from_be_bytes(encoded[..4].try_into().expect("length")) as usize;
        Ok(encoded[4..4 + length].to_vec())
    }

    fn complete_through_ffi(handle: &Handle, kit: &[u8]) -> Result<(), ()> {
        let mut status = RustCallStatus::default();
        unsafe {
            uniffi_sesame_mobile_fn_method_vaultsession_complete_recovery_setup(
                cloned(handle),
                lowered_byte_array(kit),
                &mut status,
            )
        };
        finish(status, ())
    }

    fn lock_through_ffi(handle: &Handle) {
        let mut status = RustCallStatus::default();
        unsafe { uniffi_sesame_mobile_fn_method_vaultsession_lock(cloned(handle), &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
    }

    fn released_login_fields(encoded: &[u8]) -> (Vec<u8>, Vec<u8>) {
        let username_length = i32::from_be_bytes(encoded[..4].try_into().expect("length")) as usize;
        let username = encoded[4..4 + username_length].to_vec();
        let rest = &encoded[4 + username_length..];
        let password_length = i32::from_be_bytes(rest[..4].try_into().expect("length")) as usize;
        (username, rest[4..4 + password_length].to_vec())
    }

    fn cloned(handle: &Handle) -> Handle {
        let mut status = RustCallStatus::default();
        let copy =
            unsafe { uniffi_sesame_mobile_fn_clone_vaultsession(handle.clone(), &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
        copy
    }

    fn free_session(handle: Handle) {
        let mut status = RustCallStatus::default();
        unsafe { uniffi_sesame_mobile_fn_free_vaultsession(handle, &mut status) };
        assert_eq!(status.code, RustCallStatusCode::Success);
    }

    #[test]
    fn the_detector_flags_an_unwiped_block() {
        let _serial = one_test_at_a_time();
        let (_, saw) = watched(&[DETECTOR_NEEDLE], || release_unwiped_copy(DETECTOR_NEEDLE));
        assert!(saw);
    }

    #[test]
    fn the_detector_never_misses_while_other_threads_free_blocks() {
        let _serial = one_test_at_a_time();
        let stop = Arc::new(AtomicBool::new(false));
        let churning: Vec<_> = (0..3)
            .map(|_| {
                let stop = Arc::clone(&stop);
                std::thread::spawn(move || {
                    while !stop.load(Ordering::Relaxed) {
                        drop(std::hint::black_box(vec![0_u8; 64]));
                    }
                })
            })
            .collect();
        let missed = (0..DETECTOR_ROUNDS)
            .filter(|_| {
                let (_, saw) =
                    watched(&[DETECTOR_NEEDLE], || release_unwiped_copy(DETECTOR_NEEDLE));
                !saw
            })
            .count();
        stop.store(true, Ordering::Relaxed);
        for thread in churning {
            thread.join().expect("churn thread");
        }
        assert_eq!(missed, 0, "the detector missed its own unwiped block");
    }

    #[test]
    fn unlock_through_the_rustbuffer_path_leaves_no_password_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let vault_path = directory.path_text("vault.sesame");
        build_fixture_vault(std::path::Path::new(&vault_path), 2).expect("fixture vault");

        let lowered_password = lowered_byte_array(FIXTURE_PASSWORD.as_bytes());
        let (result, saw) = watched(&[FIXTURE_PASSWORD.as_bytes()], || {
            unlock_lowered(&vault_path, lowered_password)
        });
        let handle = result.expect("unlock succeeds");
        free_session(handle);
        assert!(
            !saw,
            "unlock through the RustBuffer path left the password in a freed block"
        );

        let lowered_wrong = lowered_byte_array(WRONG_PASSWORD);
        let (result, saw) = watched(&[WRONG_PASSWORD], || {
            unlock_lowered(&vault_path, lowered_wrong)
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a failed unlock through the RustBuffer path left the password in a freed block"
        );
    }

    #[test]
    fn import_through_the_rustbuffer_path_leaves_no_password_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let vault_path = directory.path_text("vault.sesame");
        build_fixture_vault(std::path::Path::new(&vault_path), 2).expect("fixture vault");
        let vault_bytes = std::fs::read(&vault_path).expect("fixture bytes");
        let import_path = directory.path_text("imported.sesame");

        let (result, saw) = watched(&[FIXTURE_PASSWORD.as_bytes()], || {
            import_through_ffi(&vault_bytes, FIXTURE_PASSWORD.as_bytes(), &import_path)
        });
        assert!(result.is_ok());
        assert!(
            !saw,
            "import through the RustBuffer path left the password in a freed block"
        );
    }

    #[test]
    fn redeem_through_the_rustbuffer_path_leaves_no_released_password_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let vault_path = directory.path_text("vault.sesame");
        build_fixture_vault(std::path::Path::new(&vault_path), 2).expect("fixture vault");
        let handle = unlock_through_ffi(&vault_path, FIXTURE_PASSWORD.as_bytes()).expect("unlock");
        let ticket = begin_release_through_ffi(&handle, &fixture_login_id(1));

        let (encoded, saw) = watched(&[FIXTURE_FIRST_PASSWORD.as_bytes()], || {
            redeem_through_ffi(&handle, &ticket)
        });
        let (username, password) = released_login_fields(&encoded);
        assert_eq!(username, FIXTURE_FIRST_USERNAME.as_bytes());
        assert_eq!(password, FIXTURE_FIRST_PASSWORD.as_bytes());
        free_session(handle);
        assert!(
            !saw,
            "redeem through the RustBuffer path left the released password in a freed block"
        );
    }

    #[test]
    fn presence_and_reveal_through_the_rustbuffer_path_leave_no_secret_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let vault_path = directory.path_text("vault.sesame");
        build_fixture_vault(std::path::Path::new(&vault_path), 2).expect("fixture vault");
        let handle = unlock_through_ffi(&vault_path, FIXTURE_PASSWORD.as_bytes()).expect("unlock");
        let needles: [&[u8]; 3] = [
            FIXTURE_PASSWORD.as_bytes(),
            WRONG_PASSWORD,
            FIXTURE_FIRST_PASSWORD.as_bytes(),
        ];

        let (result, saw) = watched(&needles, || {
            reveal_through_ffi(&handle, &fixture_login_id(1), "password")
        });
        assert_eq!(result, Ok(FIXTURE_FIRST_PASSWORD.as_bytes().to_vec()));
        assert!(
            !saw,
            "reveal through the RustBuffer path left the secret in a freed block"
        );

        let (result, saw) = watched(&needles, || {
            grant_presence_through_ffi(&handle, FIXTURE_PASSWORD.as_bytes())
        });
        assert_eq!(result, Ok(()));
        assert!(
            !saw,
            "a granted presence through the RustBuffer path left the password in a freed block"
        );

        let (result, saw) = watched(&needles, || {
            grant_presence_through_ffi(&handle, WRONG_PASSWORD)
        });
        assert_eq!(result, Err(()));
        assert!(
            !saw,
            "a wrong password through the RustBuffer path left the password in a freed block"
        );

        lock_through_ffi(&handle);
        let (result, saw) = watched(&needles, || {
            grant_presence_through_ffi(&handle, FIXTURE_PASSWORD.as_bytes())
        });
        assert_eq!(result, Err(()));
        assert!(!saw, "a locked session left the password in a freed block");
        let (result, saw) = watched(&needles, || {
            reveal_through_ffi(&handle, &fixture_login_id(1), "password")
        });
        assert_eq!(result, Err(()));
        assert!(!saw);
        free_session(handle);
    }

    const SETUP_NAME: &str = "Fictional phone vault";
    const POLICY_FAILING_PASSWORD: &[u8] = b"qwerty-fictional-needle-67";

    #[test]
    fn creating_a_vault_through_the_rustbuffer_path_leaves_no_password_or_kit_in_freed_blocks() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let vault_path = directory.path_text("vault.sesame");
        let needles: [&[u8]; 2] = [FIXTURE_PASSWORD.as_bytes(), POLICY_FAILING_PASSWORD];

        let (_, saw) = watched_for_kits(&needles, || {
            release_unwiped_copy(b"ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2")
        });
        assert!(saw, "the detector must flag an unwiped kit");

        let (result, saw) = watched_for_kits(&needles, || {
            create_through_ffi(&vault_path, SETUP_NAME, POLICY_FAILING_PASSWORD)
        });
        assert!(result.is_err());
        assert!(!saw, "a refused password was left in a freed block");
        assert!(!std::path::Path::new(&vault_path).exists());

        let (result, saw) = watched_for_kits(&needles, || {
            create_through_ffi(&vault_path, SETUP_NAME, FIXTURE_PASSWORD.as_bytes())
        });
        let (handle, kit) = result.expect("created");
        assert_eq!(kit.len(), 29);
        assert!(
            !saw,
            "creating a vault left the password or the kit in a freed block"
        );

        let (result, saw) = watched_for_kits(&needles, || {
            create_through_ffi(&vault_path, SETUP_NAME, FIXTURE_PASSWORD.as_bytes())
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a refused destination left the password or a kit in a freed block"
        );

        let (resumed, saw) = watched_for_kits(&needles, || resume_through_ffi(&handle));
        let resumed = resumed.expect("resumed");
        assert_ne!(resumed, kit);
        assert!(!saw, "resuming left a kit in a freed block");

        let wrong_needles: [&[u8]; 2] = [&kit, &resumed];
        let (result, saw) = watched(&wrong_needles, || complete_through_ffi(&handle, &kit));
        assert_eq!(result, Err(()));
        assert!(!saw, "a stale kit was left in a freed block");

        let (result, saw) = watched(&wrong_needles, || complete_through_ffi(&handle, &resumed));
        assert_eq!(result, Ok(()));
        assert!(!saw, "a verified kit was left in a freed block");

        let (result, saw) = watched(&wrong_needles, || complete_through_ffi(&handle, &resumed));
        assert_eq!(result, Err(()));
        assert!(
            !saw,
            "a kit refused as already complete was left in a freed block"
        );

        lock_through_ffi(&handle);
        let (result, saw) = watched(&wrong_needles, || complete_through_ffi(&handle, &resumed));
        assert_eq!(result, Err(()));
        assert!(
            !saw,
            "a kit refused by a locked session was left in a freed block"
        );
        free_session(handle);
    }
}
