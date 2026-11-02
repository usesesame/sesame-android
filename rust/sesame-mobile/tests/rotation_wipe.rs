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

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched};
    use sesame_mobile::fixtures::FIXTURE_PASSWORD;
    use sesame_mobile::{create_vault, MobileError, VaultSession};

    const NEW_NEEDLE: &[u8] = b"fictional-rotation-needle-passphrase-46";
    const WRONG_KIT: &[u8] = b"QQQQQ-WWWWW-EEEEE-RRRRR-TTTTT";

    struct Directory(PathBuf);

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn no_freed_block_holds_a_password_or_kit_after_a_change() {
        let _serial = one_test_at_a_time();
        let directory = Directory(std::env::temp_dir().join(format!(
            "sesame-mobile-rotation-wipe-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        )));
        std::fs::create_dir_all(&directory.0).expect("test directory");
        let path = directory
            .0
            .join("vault.sesame")
            .to_string_lossy()
            .into_owned();
        let created = create_vault(
            path.clone(),
            "Fictional vault".to_string(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
        )
        .expect("created");
        let kit = created.recovery_kit.clone();
        created
            .session
            .complete_recovery_setup(kit.clone())
            .expect("setup complete");
        created.session.lock();
        drop(created);
        let session =
            VaultSession::unlock(path, FIXTURE_PASSWORD.as_bytes().to_vec()).expect("unlocked");
        let needles: [&[u8]; 3] = [NEW_NEEDLE, WRONG_KIT, &kit];

        let (_, saw) = watched(&needles, || release_unwiped_copy(NEW_NEEDLE));
        assert!(saw, "the detector must flag an unwiped password");

        let (result, saw) = watched(&needles, || {
            session.change_master_password(None, Some(WRONG_KIT.to_vec()), NEW_NEEDLE.to_vec())
        });
        assert!(matches!(result, Err(MobileError::WrongRecoveryKit)));
        assert!(
            !saw,
            "a refused change left a password or kit in a freed block"
        );

        let (result, saw) = watched(&needles, || {
            session.change_master_password(None, Some(kit.clone()), NEW_NEEDLE.to_vec())
        });
        assert!(result.is_ok());
        assert!(
            !saw,
            "a change left a password or the old kit in a freed block"
        );
    }
}
