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
    use sesame_mobile::fixtures::{build_vault, FIXTURE_PASSWORD};
    use sesame_mobile::{check_master_password, password_strength, VaultSession};
    use sesame_mobile::{MobileError, PolicyRule};

    const STRENGTH_NEEDLE: &[u8] = b"fictional-strength-needle-passphrase-63";
    const POLICY_NEEDLE: &[u8] = b"fictional-policy-needle-passphrase-84";
    const SHORT_NEEDLE: &[u8] = b"fi-needle-9";
    const REUSED_NEEDLE: &str = "fictional-reused-needle-passphrase-27";
    const WEAK_NEEDLE: &str = "needle-w4!";
    const OVERSIZED_UNIT: &[u8] = b"fictional-oversized-needle-passphrase-";

    fn needles() -> [&'static [u8]; 8] {
        [
            STRENGTH_NEEDLE,
            POLICY_NEEDLE,
            SHORT_NEEDLE,
            REUSED_NEEDLE.as_bytes(),
            WEAK_NEEDLE.as_bytes(),
            OVERSIZED_UNIT,
            b"fictional-strength-needle-passphrase-63\xff",
            FIXTURE_PASSWORD.as_bytes(),
        ]
    }

    struct Directory(PathBuf);

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    fn with_invalid_tail(needle: &[u8]) -> Vec<u8> {
        let mut bytes = needle.to_vec();
        bytes.push(0xff);
        bytes
    }

    fn oversized() -> Vec<u8> {
        OVERSIZED_UNIT.repeat(120)
    }

    #[test]
    fn no_freed_block_holds_a_password_after_a_strength_check() {
        let _serial = one_test_at_a_time();
        let (_, saw) = watched(&needles(), || release_unwiped_copy(STRENGTH_NEEDLE));
        assert!(saw, "the detector must flag an unwiped password");

        let (result, saw) = watched(&needles(), || password_strength(STRENGTH_NEEDLE.to_vec()));
        assert!(result.is_ok());
        assert!(!saw, "a strength check left the password in a freed block");

        let (result, saw) = watched(&needles(), || password_strength(SHORT_NEEDLE.to_vec()));
        assert!(result.is_ok());
        assert!(!saw, "a short password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            password_strength(with_invalid_tail(STRENGTH_NEEDLE))
        });
        assert!(matches!(result, Err(MobileError::InvalidInput)));
        assert!(!saw, "a rejected password was left in a freed block");

        let (result, saw) = watched(&needles(), || password_strength(oversized()));
        assert!(matches!(result, Err(MobileError::InvalidInput)));
        assert!(!saw, "an oversized password was left in a freed block");
    }

    #[test]
    fn no_freed_block_holds_a_password_after_a_policy_check() {
        let _serial = one_test_at_a_time();
        let (_, saw) = watched(&needles(), || release_unwiped_copy(POLICY_NEEDLE));
        assert!(saw, "the detector must flag an unwiped password");

        let (result, saw) = watched(&needles(), || check_master_password(POLICY_NEEDLE.to_vec()));
        assert!(result.is_ok());
        assert!(!saw, "a policy check left the password in a freed block");

        let (result, saw) = watched(&needles(), || check_master_password(SHORT_NEEDLE.to_vec()));
        assert_eq!(
            result.expect("policy").failed_rule,
            Some(PolicyRule::TooShort)
        );
        assert!(!saw, "a refused short password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            check_master_password(FIXTURE_PASSWORD.as_bytes().to_vec())
        });
        assert!(result.is_ok());
        assert!(!saw, "an accepted password was left in a freed block");

        let (result, saw) = watched(&needles(), || {
            check_master_password(with_invalid_tail(POLICY_NEEDLE))
        });
        assert!(matches!(result, Err(MobileError::InvalidInput)));
        assert!(!saw, "a rejected password was left in a freed block");

        let (result, saw) = watched(&needles(), || check_master_password(oversized()));
        assert!(matches!(result, Err(MobileError::InvalidInput)));
        assert!(!saw, "an oversized password was left in a freed block");
    }

    #[test]
    fn no_freed_block_holds_a_saved_password_after_a_health_report() {
        let _serial = one_test_at_a_time();
        let directory = Directory(std::env::temp_dir().join(format!(
            "sesame-mobile-health-wipe-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        )));
        std::fs::create_dir_all(&directory.0).expect("test directory");
        let vault_path = directory.0.join("vault.sesame");
        build_vault(&vault_path, |payload| {
            for (id, password) in [
                ("reused-1", REUSED_NEEDLE),
                ("reused-2", REUSED_NEEDLE),
                ("weak-1", WEAK_NEEDLE),
            ] {
                let mut entry = sesame_core::types::VaultEntry::default();
                entry.id = id.to_string();
                entry.title = format!("Fictional {id}");
                entry.password = password.to_string();
                entry.revision = 1;
                payload.entries.push(entry);
            }
        })
        .expect("planted vault");
        let session = VaultSession::unlock(
            vault_path.to_string_lossy().into_owned(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
        )
        .expect("unlock");

        let (report, saw) = watched(&needles(), || session.health());
        let report = report.expect("report");
        assert_eq!(report.login_count, 3);
        assert_eq!(report.reuse_groups.len(), 1);
        assert!(
            !saw,
            "a health report left a saved password in a freed block"
        );
    }
}
