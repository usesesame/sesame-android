use std::path::PathBuf;
use std::time::{Duration, Instant};

use sesame_core::loader::VaultLoader;

use crate::error::MobileError;
use crate::fixtures::FIXTURE_PASSWORD;
use crate::session::SessionCore;
use crate::setup::create_vault;
use crate::test_support::TestDir;

const PASSWORD: &[u8] = FIXTURE_PASSWORD.as_bytes();
const NEW_PASSWORD: &[u8] = b"fictional-heron-lantern-77";

struct Phone {
    _directory: TestDir,
    core: SessionCore,
    path: String,
    kit: Vec<u8>,
}

fn phone() -> Phone {
    let directory = TestDir::new();
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = create_vault(
        path.clone(),
        "Fictional phone vault".to_string(),
        PASSWORD.to_vec(),
    )
    .expect("created");
    let kit = created.recovery_kit.clone();
    created
        .session
        .complete_recovery_setup(kit.clone())
        .expect("setup complete");
    created.session.lock();
    let mut core = SessionCore::open(&path, PASSWORD).expect("unlocked");
    core.create_folder("Fictional folder").expect("folder");
    Phone {
        _directory: directory,
        core,
        path,
        kit,
    }
}

fn open(phone: &Phone, key: &[u8]) -> Result<SessionCore, MobileError> {
    SessionCore::open_with_device_key(&phone.path, key, None)
}

fn refusal(phone: &Phone, key: &[u8]) -> Option<MobileError> {
    open(phone, key).err()
}

#[test]
fn a_saved_key_opens_the_vault_also_after_later_edits() {
    let mut phone = phone();
    let key = phone
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    phone.core.create_folder("Another folder").expect("folder");
    phone.core.lock();
    let opened = open(&phone, &key).expect("opens");
    assert_eq!(opened.folder_list().expect("folders").len(), 2);
}

#[test]
fn a_saved_key_needs_the_master_password_and_wrong_tries_must_wait() {
    let mut phone = phone();
    let now = Instant::now();
    for _ in 0..3 {
        assert_eq!(
            phone
                .core
                .device_unlock_key(now, b"fictional-wrong-password"),
            Err(MobileError::PasswordIncorrect)
        );
    }
    assert_eq!(
        phone.core.device_unlock_key(now, PASSWORD),
        Err(MobileError::PresenceCooldown)
    );
    let later = now + Duration::from_secs(6);
    assert!(phone.core.device_unlock_key(later, PASSWORD).is_ok());
    phone.core.lock();
    assert_eq!(
        phone.core.device_unlock_key(later, PASSWORD),
        Err(MobileError::Locked)
    );
}

#[test]
fn a_new_master_password_stops_the_saved_key() {
    let mut phone = phone();
    let key = phone
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    let kit = phone.kit.clone();
    phone
        .core
        .change_master_password(Instant::now(), Some(PASSWORD), Some(&kit), NEW_PASSWORD)
        .expect("changed");
    assert_eq!(refusal(&phone, &key), Some(MobileError::DeviceKeyStale));
}

#[test]
fn a_new_password_wrap_or_kit_stops_the_saved_key_even_when_the_vault_key_stays() {
    let mut phone = phone();
    let key = phone
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    let path = PathBuf::from(&phone.path);
    let original = VaultLoader::read(&path).expect("file");

    let mut other_password = original.clone();
    other_password.key_wrap = original.recovery_wrap.clone().expect("recovery wrap");
    std::fs::write(&path, serde_json::to_vec(&other_password).expect("json")).expect("written");
    assert_eq!(refusal(&phone, &key), Some(MobileError::DeviceKeyStale));

    let mut other_kit = original.clone();
    other_kit.recovery_wrap = Some(original.key_wrap.clone());
    std::fs::write(&path, serde_json::to_vec(&other_kit).expect("json")).expect("written");
    assert_eq!(refusal(&phone, &key), Some(MobileError::DeviceKeyStale));

    std::fs::write(&path, serde_json::to_vec(&original).expect("json")).expect("written");
    assert!(open(&phone, &key).is_ok());
}

#[test]
fn a_replaced_vault_stops_the_saved_key() {
    let mut first = phone();
    let key = first
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    let second = phone();
    std::fs::copy(&second.path, &first.path).expect("replaced");
    assert_eq!(refusal(&first, &key), Some(MobileError::DeviceKeyStale));
}

#[test]
fn a_damaged_saved_key_opens_nothing() {
    let mut phone = phone();
    let key = phone
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    for length in [0, 31, 32, key.len() - 1] {
        assert_eq!(
            refusal(&phone, &key[..length]),
            Some(MobileError::DeviceKeyStale)
        );
    }
    let mut changed = key;
    changed[0] ^= 1;
    assert!(open(&phone, &changed).is_err());
}

#[test]
fn a_new_master_password_refused_over_a_changed_vault_leaves_the_saved_key_working() {
    let mut phone = phone();
    let key = phone
        .core
        .device_unlock_key(Instant::now(), PASSWORD)
        .expect("key");
    let path = PathBuf::from(&phone.path);
    let ours = std::fs::read(&path).expect("vault");
    let mut elsewhere = open(&phone, &key).expect("second program");
    elsewhere.create_folder("Made elsewhere").expect("saved");
    let changed = std::fs::read(&path).expect("changed vault");
    assert_ne!(changed, ours);

    let kit = phone.kit.clone();
    let result =
        phone
            .core
            .change_master_password(Instant::now(), Some(PASSWORD), Some(&kit), NEW_PASSWORD);

    assert_eq!(result.err(), Some(MobileError::VaultChangedOnDisk));
    assert_eq!(std::fs::read(&path).expect("vault"), changed);
    assert!(open(&phone, &key).is_ok());
}
