use std::path::PathBuf;

use sesame_mobile::fixtures::FIXTURE_PASSWORD;
use sesame_mobile::{create_vault, ItemKind, MobileError, VaultSession};

struct Directory(PathBuf);

impl Drop for Directory {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn vault() -> (Directory, String, Vec<u8>) {
    let directory = Directory(std::env::temp_dir().join(format!(
            "sesame-recovery-unlock-{}-{}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        )));
    std::fs::create_dir(&directory.0).expect("directory");
    let path = directory
        .0
        .join("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = create_vault(
        path.clone(),
        "Fictional recovery vault".into(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    let kit = created.recovery_kit.clone();
    created
        .session
        .complete_recovery_setup(kit.clone())
        .expect("setup");
    created.session.lock();
    (directory, path, kit)
}

#[test]
fn a_recovery_kit_opens_the_vault_without_granting_presence_and_can_reset_the_password() {
    let (_directory, path, kit) = vault();
    let session = VaultSession::unlock_recovery(path.clone(), kit.clone()).expect("recovered");
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional recovery vault"
    );
    assert!(matches!(
        session.reveal_field("missing".into(), ItemKind::Login, "password".into()),
        Err(MobileError::ItemNotFound)
    ));
    assert!(matches!(
        session.request_recovery_replacement(),
        Err(MobileError::PresenceRequired)
    ));
    let changed = session
        .change_master_password(None, Some(kit), b"fictional-heron-lantern-77".to_vec())
        .expect("reset password");
    assert_eq!(changed.recovery_kit.len(), 29);
    session.lock();
    assert!(VaultSession::unlock(path.clone(), FIXTURE_PASSWORD.as_bytes().to_vec()).is_err());
    assert!(VaultSession::unlock(path, b"fictional-heron-lantern-77".to_vec()).is_ok());
}

#[test]
fn wrong_malformed_and_oversized_kits_never_change_the_vault() {
    let (directory, path, _) = vault();
    let before = std::fs::read(directory.0.join("vault.sesame")).expect("before");
    for kit in [
        vec![],
        vec![255],
        vec![b'A'; 257],
        b"QQQQQ-WWWWW-EEEEE-RRRRR-TTTTT".to_vec(),
    ] {
        assert!(VaultSession::unlock_recovery(path.clone(), kit).is_err());
    }
    assert_eq!(
        std::fs::read(directory.0.join("vault.sesame")).expect("after"),
        before
    );
    assert!(VaultSession::unlock(path, FIXTURE_PASSWORD.as_bytes().to_vec()).is_ok());
}
