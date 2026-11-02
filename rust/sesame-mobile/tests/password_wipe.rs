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

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched, watched_for_kits};
    use sesame_mobile::fixtures::{build_fixture_vault, FIXTURE_PASSWORD};
    use sesame_mobile::{create_vault, import_vault, VaultSession};

    const WRONG_PASSWORD: &[u8] = b"fictional-wrong-needle-passphrase-51";
    const OVERSIZED_PASSWORD_UNIT: &[u8] = b"fictional-oversized-needle-passphrase-";

    fn needles() -> [&'static [u8]; 3] {
        [
            FIXTURE_PASSWORD.as_bytes(),
            WRONG_PASSWORD,
            OVERSIZED_PASSWORD_UNIT,
        ]
    }

    struct Directory(PathBuf);

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn oversized_password() -> Vec<u8> {
        OVERSIZED_PASSWORD_UNIT.repeat(120)
    }

    #[test]
    fn no_freed_block_holds_a_password_after_unlock_or_import() {
        let _serial = one_test_at_a_time();
        let directory = Directory(std::env::temp_dir().join(format!(
        "sesame-mobile-wipe-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |elapsed| elapsed.as_nanos())
    )));
        std::fs::create_dir_all(&directory.0).expect("test directory");
        let vault_path = directory.0.join("vault.sesame");
        build_fixture_vault(&vault_path, 2).expect("fixture vault");
        let vault_text = vault_path.to_string_lossy().into_owned();
        let vault_bytes = std::fs::read(&vault_path).expect("fixture bytes");
        let import_text = directory
            .0
            .join("imported.sesame")
            .to_string_lossy()
            .into_owned();

        let (_, saw) = watched(&needles(), || {
            release_unwiped_copy(FIXTURE_PASSWORD.as_bytes())
        });
        assert!(saw, "the detector must flag an unwiped password");

        let (session, saw) = watched(&needles(), || {
            VaultSession::unlock(vault_text.clone(), FIXTURE_PASSWORD.as_bytes().to_vec())
        });
        assert!(session.is_ok());
        assert!(!saw, "unlock left the password in a freed block");

        let (result, saw) = watched(&needles(), || {
            VaultSession::unlock(vault_text.clone(), WRONG_PASSWORD.to_vec())
        });
        assert!(result.is_err());
        assert!(!saw, "a failed unlock left the password in a freed block");

        let (result, saw) = watched(&needles(), || {
            import_vault(
                vault_bytes.clone(),
                FIXTURE_PASSWORD.as_bytes().to_vec(),
                import_text.clone(),
            )
        });
        assert!(result.is_ok());
        assert!(!saw, "import left the password in a freed block");

        let (result, saw) = watched(&needles(), || {
            import_vault(
                vault_bytes.clone(),
                WRONG_PASSWORD.to_vec(),
                import_text.clone(),
            )
        });
        assert!(result.is_err());
        assert!(!saw, "a failed import left the password in a freed block");

        let mut not_utf8 = FIXTURE_PASSWORD.as_bytes().to_vec();
        not_utf8.push(0xff);
        let (result, saw) = watched(&needles(), || {
            VaultSession::unlock(vault_text.clone(), not_utf8)
        });
        assert!(result.is_err());
        assert!(!saw, "a rejected password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            VaultSession::unlock(vault_text.clone(), oversized_password())
        });
        assert!(result.is_err());
        assert!(!saw, "an oversized password was left in a freed block");
    }

    #[test]
    fn no_freed_block_holds_a_password_after_a_presence_grant() {
        let _serial = one_test_at_a_time();
        let directory = Directory(std::env::temp_dir().join(format!(
            "sesame-mobile-presence-wipe-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        )));
        std::fs::create_dir_all(&directory.0).expect("test directory");
        let vault_path = directory.0.join("vault.sesame");
        build_fixture_vault(&vault_path, 2).expect("fixture vault");
        let vault_text = vault_path.to_string_lossy().into_owned();

        let (_, saw) = watched(&needles(), || release_unwiped_copy(WRONG_PASSWORD));
        assert!(saw, "the detector must flag an unwiped password");

        let session =
            VaultSession::unlock(vault_text, FIXTURE_PASSWORD.as_bytes().to_vec()).expect("unlock");

        let (result, saw) = watched(&needles(), || {
            session.grant_presence(FIXTURE_PASSWORD.as_bytes().to_vec())
        });
        assert!(result.is_ok());
        assert!(
            !saw,
            "a granted presence left the password in a freed block"
        );

        let (result, saw) = watched(&needles(), || {
            session.grant_presence(WRONG_PASSWORD.to_vec())
        });
        assert!(result.is_err());
        assert!(!saw, "a wrong password was left in a freed block");

        let mut not_utf8 = FIXTURE_PASSWORD.as_bytes().to_vec();
        not_utf8.push(0xff);
        let (result, saw) = watched(&needles(), || session.grant_presence(not_utf8));
        assert!(result.is_err());
        assert!(!saw, "a rejected password was left in a freed block");

        let (result, saw) = watched(&needles(), || session.grant_presence(oversized_password()));
        assert!(result.is_err());
        assert!(!saw, "an oversized password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            session.grant_presence(FIXTURE_PASSWORD.as_bytes().to_vec())
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a password refused during the cooldown was left in a freed block"
        );

        session.lock();
        let (result, saw) = watched(&needles(), || {
            session.grant_presence(FIXTURE_PASSWORD.as_bytes().to_vec())
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a password refused by a locked session was left in a freed block"
        );
    }

    const SETUP_NAME: &str = "Fictional phone vault";
    const POLICY_FAILING_PASSWORD: &[u8] = b"qwerty-fictional-needle-67";
    const TOO_SHORT_PASSWORD: &[u8] = b"tiny-ndl-91";

    #[test]
    fn no_freed_block_holds_a_password_or_kit_after_creating_or_finishing_a_vault() {
        let _serial = one_test_at_a_time();
        let directory = Directory(std::env::temp_dir().join(format!(
            "sesame-mobile-create-wipe-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        )));
        std::fs::create_dir_all(&directory.0).expect("test directory");
        let vault_text = directory
            .0
            .join("vault.sesame")
            .to_string_lossy()
            .into_owned();
        let needles: [&[u8]; 5] = [
            FIXTURE_PASSWORD.as_bytes(),
            WRONG_PASSWORD,
            OVERSIZED_PASSWORD_UNIT,
            POLICY_FAILING_PASSWORD,
            TOO_SHORT_PASSWORD,
        ];

        let (_, saw) = watched_for_kits(&needles, || {
            release_unwiped_copy(b"ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2")
        });
        assert!(saw, "the detector must flag an unwiped kit");

        for refused in [
            POLICY_FAILING_PASSWORD.to_vec(),
            TOO_SHORT_PASSWORD.to_vec(),
            oversized_password(),
            [FIXTURE_PASSWORD.as_bytes(), &[0xff]].concat(),
            Vec::new(),
        ] {
            let (result, saw) = watched_for_kits(&needles, || {
                create_vault(vault_text.clone(), SETUP_NAME.to_string(), refused)
            });
            assert!(result.is_err());
            assert!(!saw, "a refused master password was left in a freed block");
            assert!(!std::path::Path::new(&vault_text).exists());
        }

        let (result, saw) = watched_for_kits(&needles, || {
            create_vault(
                vault_text.clone(),
                SETUP_NAME.to_string(),
                FIXTURE_PASSWORD.as_bytes().to_vec(),
            )
        });
        let created = result.expect("created");
        assert!(
            !saw,
            "creating a vault left the password or the kit in a freed block"
        );

        let (result, saw) = watched_for_kits(&needles, || {
            create_vault(
                vault_text.clone(),
                SETUP_NAME.to_string(),
                FIXTURE_PASSWORD.as_bytes().to_vec(),
            )
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a refused destination left the password in a freed block"
        );

        let (resumed, saw) = watched_for_kits(&needles, || created.session.resume_recovery_setup());
        let resumed = resumed.expect("resumed");
        assert!(!saw, "resuming setup left a kit in a freed block");

        let kit_needles: [&[u8]; 2] = [&created.recovery_kit, &resumed];
        let (result, saw) = watched(&kit_needles, || {
            created
                .session
                .complete_recovery_setup(created.recovery_kit.clone())
        });
        assert!(result.is_err());
        assert!(!saw, "a stale kit was left in a freed block");

        let mut not_utf8 = resumed.clone();
        not_utf8.push(0xff);
        let (result, saw) = watched(&kit_needles, || {
            created.session.complete_recovery_setup(not_utf8)
        });
        assert!(result.is_err());
        assert!(!saw, "a rejected kit was left in a freed block");

        let (result, saw) = watched(&kit_needles, || {
            created.session.complete_recovery_setup(resumed.clone())
        });
        assert!(result.is_ok());
        assert!(!saw, "a verified kit was left in a freed block");

        let (result, saw) = watched(&kit_needles, || {
            created.session.complete_recovery_setup(resumed.clone())
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a kit refused as already complete was left in a freed block"
        );

        created.session.lock();
        let (result, saw) = watched(&kit_needles, || {
            created.session.complete_recovery_setup(resumed.clone())
        });
        assert!(result.is_err());
        assert!(
            !saw,
            "a kit refused by a locked session was left in a freed block"
        );
    }
}
