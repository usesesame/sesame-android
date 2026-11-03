#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod common;

#[cfg(not(all(target_os = "linux", target_env = "gnu")))]
#[test]
fn residue_checks_require_linux_with_glibc() {
    panic!("The freed block watcher requires Linux with glibc.");
}

#[cfg(all(target_os = "linux", target_env = "gnu"))]
mod residue {
    use std::path::PathBuf;

    use crate::common::{one_test_at_a_time, release_unwiped_copy, watched};
    use sesame_mobile::fixtures::{build_all_kinds_vault, FIXTURE_PASSWORD};
    use sesame_mobile::{create_vault, ItemKind, MobileError, VaultSession};

    const NEEDLE: &[u8] = b"fictional-attachment-transfer-needle-53";

    struct Directory(PathBuf);

    impl Directory {
        fn new() -> Self {
            let path = std::env::temp_dir().join(format!(
                "sesame-mobile-transfer-wipe-{}-{}",
                std::process::id(),
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .map_or(0, |elapsed| elapsed.as_nanos())
            ));
            std::fs::create_dir(&path).expect("directory");
            Self(path)
        }
    }

    impl Drop for Directory {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn attachment_buffers_are_wiped_after_add_read_and_locked_refusal() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let path = directory.0.join("vault.sesame");
        build_all_kinds_vault(&path).expect("fixture");
        let session = VaultSession::unlock(
            path.to_string_lossy().into_owned(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
        )
        .expect("unlocked");
        let id = session.items(Some(ItemKind::Document)).expect("documents")[0]
            .id
            .clone();
        let revision = session.item_detail(id.clone()).expect("detail").revision;
        let (_, saw) = watched(&[NEEDLE], || release_unwiped_copy(NEEDLE));
        assert!(saw, "the detector must see an unwiped buffer");
        let (added, saw) = watched(&[NEEDLE], || {
            session.add_document_attachment(
                id.clone(),
                revision,
                "fictional.txt".into(),
                "text/plain".into(),
                NEEDLE.to_vec(),
            )
        });
        assert!(!saw, "adding left an attachment in freed memory");
        let revision = added.expect("added").revision;
        let attachment = session
            .document_attachments(id.clone())
            .expect("list")
            .last()
            .expect("attachment")
            .id
            .clone();
        session
            .grant_presence(FIXTURE_PASSWORD.as_bytes().to_vec())
            .expect("presence");
        let (_, saw) = watched(&[NEEDLE], || {
            let bytes = session
                .read_document_attachment(id.clone(), attachment, revision)
                .expect("read");
            assert_eq!(bytes, NEEDLE);
            drop(bytes);
        });
        assert!(!saw, "reading left an attachment in freed memory");
        session.lock();
        let (result, saw) = watched(&[NEEDLE], || {
            session.add_document_attachment(
                id,
                revision,
                "fictional.txt".into(),
                "text/plain".into(),
                NEEDLE.to_vec(),
            )
        });
        assert!(matches!(result, Err(MobileError::Locked)));
        assert!(!saw, "refusal left attachment bytes in freed memory");
    }

    #[test]
    fn recovery_password_buffers_are_wiped_on_early_and_locked_refusal() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let path = directory.0.join("vault.sesame");
        build_all_kinds_vault(&path).expect("fixture");
        let session = VaultSession::unlock(
            path.to_string_lossy().into_owned(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
        )
        .expect("unlocked");
        let needle = FIXTURE_PASSWORD.as_bytes();
        let (_, saw) = watched(&[needle], || release_unwiped_copy(needle));
        assert!(saw, "the detector must see an unwiped password");
        let (result, saw) = watched(&[needle], || {
            session.complete_recovery_replacement(needle.to_vec())
        });
        assert!(result.is_err());
        assert!(!saw, "refusal left a recovery password in freed memory");
        session.lock();
        let (result, saw) = watched(&[needle], || {
            session.complete_recovery_replacement(needle.to_vec())
        });
        assert!(matches!(result, Err(MobileError::Locked)));
        assert!(
            !saw,
            "locked refusal left a recovery password in freed memory"
        );
    }

    #[test]
    fn recovery_unlock_wipes_the_supplied_kit_on_success_and_refusal() {
        let _serial = one_test_at_a_time();
        let directory = Directory::new();
        let path = directory
            .0
            .join("vault.sesame")
            .to_string_lossy()
            .into_owned();
        let created = create_vault(
            path.clone(),
            "Fictional vault".into(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
        )
        .expect("created");
        let kit = created.recovery_kit.clone();
        created
            .session
            .complete_recovery_setup(kit.clone())
            .expect("setup");
        created.session.lock();
        let (result, saw) = watched(&[&kit], || {
            VaultSession::unlock_recovery(path.clone(), kit.clone())
        });
        assert!(result.is_ok());
        assert!(!saw, "recovery unlock left a kit in freed memory");
        let wrong = b"QQQQQ-WWWWW-EEEEE-RRRRR-TTTTT";
        let (result, saw) = watched(&[wrong], || {
            VaultSession::unlock_recovery(path, wrong.to_vec())
        });
        assert!(matches!(result, Err(MobileError::WrongRecoveryKit)));
        assert!(!saw, "refused recovery unlock left a kit in freed memory");
    }
}
