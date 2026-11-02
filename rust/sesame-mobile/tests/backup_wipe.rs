#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod common;

#[cfg(not(all(target_os = "linux", target_env = "gnu")))]
#[test]
fn the_residue_watcher_needs_linux_with_glibc() {
    panic!("the freed block watcher interposes glibc free and runs only on Linux with glibc, so this suite cannot check for residue on this host");
}

#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod residue {
    use std::path::{Path, PathBuf};

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched};
    use sesame_mobile::fixtures::{build_vault, FIXTURE_PASSWORD};
    use sesame_mobile::{import_vault, MobileError, VaultSession};

    const BACKUP_PASSWORD: &str = "fictional-backup-needle-passphrase-58";
    const WRONG_NEEDLE: &[u8] = b"fictional-wrong-needle-passphrase-31";

    fn needles() -> [&'static [u8]; 2] {
        [BACKUP_PASSWORD.as_bytes(), WRONG_NEEDLE]
    }

    struct Directory(PathBuf);

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn directory(label: &str) -> Directory {
        let path = std::env::temp_dir().join(format!(
            "sesame-mobile-{label}-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        ));
        std::fs::create_dir_all(&path).expect("test directory");
        Directory(path)
    }

    fn backup_bytes(folder: &Path) -> Vec<u8> {
        let path = folder.join("backup.sesame");
        let (opened, kit) =
            sesame_core::api::create_vault(BACKUP_PASSWORD, "Fictional backup").expect("created");
        let mut session =
            sesame_core::UnlockedVault::from_opened(path.clone(), &opened).expect("opened");
        drop(opened);
        sesame_core::storage::complete_recovery_setup_for_session(&mut session, &kit)
            .expect("setup complete");
        std::fs::read(path).expect("backup bytes")
    }

    fn installed(folder: &Path) -> std::sync::Arc<VaultSession> {
        let source = folder.join("source.sesame");
        build_vault(&source, |_| {}).expect("phone vault");
        let vault = folder.join("phone").join("vault.sesame");
        std::fs::create_dir_all(vault.parent().expect("phone folder")).expect("phone folder");
        let text = vault.to_string_lossy().into_owned();
        import_vault(
            std::fs::read(&source).expect("source bytes"),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
            text.clone(),
        )
        .expect("installed");
        VaultSession::unlock(text, FIXTURE_PASSWORD.as_bytes().to_vec()).expect("unlocked")
    }

    #[test]
    fn no_freed_block_holds_the_backup_password_after_inspecting_and_replacing() {
        let _serial = one_test_at_a_time();
        let folder = directory("backup-wipe");
        let backup = backup_bytes(&folder.0);
        let session = installed(&folder.0);

        let (_, saw) = watched(&needles(), || release_unwiped_copy(WRONG_NEEDLE));
        assert!(saw, "the detector must flag an unwiped password");

        let (result, saw) = watched(&needles(), || {
            session.inspect_backup(backup.clone(), WRONG_NEEDLE.to_vec())
        });
        assert!(matches!(result, Err(MobileError::BackupWrongSecret)));
        assert!(!saw, "a refused backup password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            session.inspect_backup(backup.clone(), BACKUP_PASSWORD.as_bytes().to_vec())
        });
        let inspection = result.expect("inspected");
        assert!(
            !saw,
            "an inspection left the backup password in a freed block"
        );

        let (result, saw) = watched(&needles(), || {
            session.replace_from_backup(inspection.token.clone(), inspection.case)
        });
        assert!(result.is_ok());
        assert!(
            !saw,
            "a replacement left the backup password in a freed block"
        );
    }
}
