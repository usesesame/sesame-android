use std::sync::{Arc, Mutex};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use serde::Deserialize;
use serde_json::json;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::{Credential, VaultLoader};
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{
    add_entry, build_header, create_entry, plan_header, remove_entry, seal_label, NewDevice,
};
use sesame_sync::header::Header;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::request::KeyPackageV3;
use sesame_sync::state::SyncState;

use super::fake::{FakeKeys, FakeProtector, FakeReply, FakeServer, RecordingPause, PASSWORD};
use super::link_tests::{inner, service};
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::protector::ProtectionAdapter;
use crate::sync::{SyncDeviceProtector, SyncFailure, SyncOutcome, SyncService, SyncTransport};

const ACCEPTED_AT: &str = "2026-01-01T00:00:00Z";
const ACCEPTED_UNIX: u64 = 1_767_225_600;
const NEW_KEY: [u8; 32] = [9u8; 32];

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ActivateRequest {
    package_digest: String,
}

struct KeyWorld {
    keys: FakeKeys,
    phone: DeviceIdentity,
    old_key: [u8; 32],
    vault_id: String,
    entries: Vec<DeviceListEntry>,
    package: KeyPackageV3,
    header: Header,
    ciphertext: String,
    activated: bool,
    activation_digests: Vec<String>,
}

impl KeyWorld {
    fn new() -> Arc<Mutex<Self>> {
        let keys = FakeKeys::new(13, "official-key");
        let creator = DeviceIdentity::generate().expect("creator");
        let phone = DeviceIdentity::generate().expect("phone");
        let removed = DeviceIdentity::generate().expect("removed");
        let old_key = fixture_key();
        let vault_id = fixture_payload().vault_id.clone().expect("vault id");
        let label = |device: &DeviceIdentity, name: &str| {
            seal_label(&old_key, &vault_id, &device.device_id, name).expect("label")
        };
        let create = create_entry(&creator, &vault_id, &label(&creator, "Fictional laptop"));
        let mut list = DeviceList::verify(std::slice::from_ref(&create)).expect("list");
        let mut entries = vec![create];
        for (device, name) in [(&phone, "Android phone"), (&removed, "Fictional tablet")] {
            let entry = add_entry(
                &creator,
                &list,
                &NewDevice {
                    device_id: &device.device_id,
                    signing_key: &URL_SAFE_NO_PAD.encode(device.signing_public_key()),
                    package_key: &URL_SAFE_NO_PAD.encode(device.package_public_key()),
                },
                &label(device, name),
                0,
            )
            .expect("add");
            list.extend(&entry).expect("extend");
            entries.push(entry);
        }
        let payload = fixture_payload();
        let plan = plan_header(&creator.device_id, &list, None).expect("plan");
        let serialized = serialize_payload(&payload).expect("serialize");
        let blob = encrypt_bytes(&old_key, &serialized, &plan.aad()).expect("encrypt");
        let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("nonce");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&blob.ciphertext)
            .expect("ciphertext");
        let header = build_header(&creator, &plan, &nonce, &ciphertext);
        let removal = remove_entry(&creator, &list, &removed.device_id).expect("removal");
        entries.push(removal.clone());
        let sealed = sesame_sync::keys::seal_for_recipient(
            &NEW_KEY,
            &phone.package_public_key(),
            &vault_id,
            removal.epoch_after,
        )
        .expect("package");
        let package = creator.sign_key_package(KeyPackageV3 {
            vault_id: vault_id.clone(),
            sender_device_id: creator.device_id.clone(),
            recipient_device_id: phone.device_id.clone(),
            vault_epoch: removal.epoch_after,
            entry_digest: removal.digest(),
            ciphertext: URL_SAFE_NO_PAD.encode(sealed),
            signature: String::new(),
        });
        Arc::new(Mutex::new(Self {
            keys,
            phone,
            old_key,
            vault_id,
            entries,
            package,
            header,
            ciphertext: blob.ciphertext.clone(),
            activated: false,
            activation_digests: Vec::new(),
        }))
    }

    fn state(&self) -> FakeReply {
        FakeReply::json(
            200,
            json!({
                "vaultId": self.vault_id,
                "vaultEpoch": self.package.vault_epoch,
                "currentRevision": 1,
                "deviceState": "approved",
                "activatedEpoch": if self.activated { self.package.vault_epoch } else { 1 },
                "deviceId": self.phone.device_id,
            }),
        )
    }

    fn served(&self) -> serde_json::Value {
        let mut value = serde_json::to_value(&self.header).expect("header");
        value["digest"] = json!(self.header.digest());
        value["receipt"] = json!(self.keys.receipt(&self.header, ACCEPTED_UNIX));
        value["acceptedAt"] = json!(ACCEPTED_AT);
        value
    }

    fn activate(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: ActivateRequest = serde_json::from_slice(&request.body).expect("activate");
        assert_eq!(body.package_digest, self.package.digest());
        self.activation_digests.push(body.package_digest);
        self.activated = true;
        FakeReply::empty(204)
    }

    fn handle(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let endpoint = request.endpoint().split('?').next().unwrap_or_default();
        match (request.method.as_str(), endpoint) {
            ("GET", "/v1/capabilities") => FakeReply::bytes(200, self.keys.capabilities(None)),
            ("POST", "/v1/desktop/link") => super::fake::link_response("Android phone"),
            ("GET", "/v1/sync/checkpoints") => FakeReply::json(200, json!({"checkpoints": []})),
            ("POST", "/v1/sync/checkpoints") => FakeReply::empty(204),
            ("GET", "/v1/sync/state") => self.state(),
            ("GET", "/v1/sync/device-list") => {
                let after = query_number(request.endpoint(), "after");
                let entries: Vec<&DeviceListEntry> = self
                    .entries
                    .iter()
                    .filter(|entry| entry.index > after)
                    .collect();
                FakeReply::json(200, json!({"entries": entries}))
            }
            ("GET", "/v1/sync/headers") => {
                let after = query_number(request.endpoint(), "after");
                let headers = if self.header.revision > after {
                    vec![self.served()]
                } else {
                    Vec::new()
                };
                FakeReply::json(200, json!({ "headers": headers }))
            }
            ("GET", "/v1/sync/snapshot") => FakeReply::json(
                200,
                json!({
                    "header": self.header,
                    "acceptedAt": ACCEPTED_AT,
                    "ciphertext": self.ciphertext,
                }),
            ),
            ("GET", "/v1/sync/key-package") => {
                FakeReply::json(200, json!({"package": self.package}))
            }
            ("POST", "/v1/sync/activate") => self.activate(request),
            _ => FakeReply::json(404, json!({"error":{"code":"sync_not_found"}})),
        }
    }
}

fn query_number(endpoint: &str, name: &str) -> u64 {
    endpoint
        .split('?')
        .nth(1)
        .and_then(|query| {
            query.split('&').find_map(|pair| {
                let (key, value) = pair.split_once('=')?;
                (key == name).then(|| value.parse().ok())?
            })
        })
        .unwrap_or(0)
}

fn fixture_key() -> [u8; 32] {
    let opened = VaultLoader::load(
        crate::test_support::fixture_bytes(),
        Credential::MasterPassword(PASSWORD),
    )
    .expect("fixture opens");
    let mut key = [0u8; 32];
    key.copy_from_slice(&*opened.key);
    key
}

fn fixture_payload() -> sesame_core::types::VaultPayload {
    let opened = VaultLoader::load(
        crate::test_support::fixture_bytes(),
        Credential::MasterPassword(PASSWORD),
    )
    .expect("fixture opens");
    opened.payload.clone()
}

fn local_digest(session: &Arc<VaultSession>) -> String {
    session
        .with_core(|core| {
            let payload = core.open_payload()?;
            let bytes =
                serde_json::to_vec(&*payload).map_err(|_| crate::error::MobileError::Internal)?;
            Ok(sesame_sync::state::payload_digest(&bytes))
        })
        .expect("digest")
}

fn local_session() -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked");
    (session, directory)
}

fn install_state(service: &Arc<crate::sync::SyncService>, world: &KeyWorld, digest: String) {
    let mut state = SyncState::new(&world.vault_id, &world.phone.device_id);
    state.entries = world.entries.clone();
    state.activated_epoch = 1;
    state.payload_digest = digest;
    state.head = Some(world.header.clone());
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(service).protector));
    world
        .phone
        .save_with(&files::identity_path(&inner(service).dir), &adapter)
        .expect("identity");
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(service).dir),
        &state,
        &adapter,
    )
    .expect("state");
}

fn key_service(
    world: &Arc<Mutex<KeyWorld>>,
) -> (
    Arc<crate::sync::SyncService>,
    Arc<FakeServer>,
    Arc<FakeProtector>,
) {
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(world);
        move |request| world.lock().expect("world").handle(request)
    });
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    (service, server, protector)
}

struct Prepared {
    world: Arc<Mutex<KeyWorld>>,
    service: Arc<crate::sync::SyncService>,
    session: Arc<VaultSession>,
    directory: crate::test_support::TestDir,
}

fn prepared() -> Prepared {
    let world = KeyWorld::new();
    let (service, _server, _protector) = key_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    Prepared {
        world,
        service,
        session,
        directory,
    }
}

fn state_of(service: &Arc<crate::sync::SyncService>) -> SyncState {
    sesame_sync::state::read_protected_with(
        &files::state_path(&inner(service).dir),
        &ProtectionAdapter::new(Arc::clone(&inner(service).protector)),
    )
    .expect("state")
}

fn session_key(session: &Arc<VaultSession>) -> [u8; 32] {
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            vault
                .expose_vault_key(|key| Ok(*key))
                .map_err(|_| crate::error::MobileError::Internal)
        })
        .expect("key")
}

#[test]
fn a_phone_that_has_not_taken_the_current_key_asks_for_it() {
    let prepared = prepared();
    let status = prepared
        .service
        .sync_now(Arc::clone(&prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(status.vault_epoch, 1);
}

#[test]
fn taking_the_new_key_needs_the_master_password_and_activates_the_epoch() {
    let prepared = prepared();
    let result = prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");
    assert!(!result.recovery_kit.is_empty());
    assert_eq!(result.vault_epoch, 2);
    assert_eq!(session_key(&prepared.session), NEW_KEY);
    let state = state_of(&prepared.service);
    assert_eq!(state.activated_epoch, 2);
    let world = prepared.world.lock().expect("world");
    assert!(world.activated);
    assert_eq!(world.activation_digests, vec![world.package.digest()]);
    drop(world);
    let status = prepared
        .service
        .sync_now(Arc::clone(&prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(status.vault_epoch, 2);
}

#[test]
fn a_wrong_master_password_does_not_take_the_key() {
    let prepared = prepared();
    let result = prepared.service.sync_take_new_key(
        Arc::clone(&prepared.session),
        b"fictional-wrong-password-00".to_vec(),
    );
    assert_eq!(result, Err(SyncFailure::InvalidInput));
    assert_eq!(
        session_key(&prepared.session),
        prepared.world.lock().expect("world").old_key
    );
    assert!(!prepared.world.lock().expect("world").activated);
    assert_eq!(state_of(&prepared.service).activated_epoch, 1);
    let status = prepared
        .service
        .sync_now(Arc::clone(&prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
}

#[test]
fn the_same_master_password_still_opens_the_vault_after_a_wrong_attempt() {
    let prepared = prepared();
    let result = prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), b"not-the-password".to_vec());
    assert!(result.is_err());
    prepared.session.lock();
    let path = prepared
        .directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let reopened =
        VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked again");
    assert_eq!(reopened.vault_name().expect("name"), "Fictional Vault");
}

fn conflict_copy(
    service: &Arc<crate::sync::SyncService>,
    session: &Arc<VaultSession>,
    vault_name: &str,
) {
    let directory = sesame_sync::conflict_backup::backup_dir(&inner(service).dir);
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            let mut payload = (*core.open_payload()?).clone();
            payload.vault_name = vault_name.to_string();
            let bytes =
                serde_json::to_vec(&payload).map_err(|_| crate::error::MobileError::Internal)?;
            sesame_sync::conflict_backup::write_verified(
                &directory,
                vault,
                sesame_sync::conflict_backup::Side::OtherDevice,
                1,
                &bytes,
                "1700000000",
            )
            .map_err(|_| crate::error::MobileError::StorageFailed)?;
            Ok(())
        })
        .expect("conflict copy");
}

#[test]
fn older_conflict_copies_still_list_and_restore_after_taking_a_new_key() {
    let prepared = prepared();
    conflict_copy(
        &prepared.service,
        &prepared.session,
        "Fictional earlier copy",
    );
    let old_key = session_key(&prepared.session);
    prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");
    let directory = sesame_sync::conflict_backup::backup_dir(&inner(&prepared.service).dir);
    assert!(sesame_sync::conflict_backup::list(&directory, &old_key).is_empty());
    let listed = prepared
        .service
        .sync_list_conflict_backups(Arc::clone(&prepared.session))
        .expect("backups");
    assert_eq!(listed.len(), 1);
    assert!(listed[0].readable);
    assert_eq!(listed[0].revision, 1);
    assert_eq!(listed[0].side, "other-device");
    assert_eq!(listed[0].created_at, "1700000000");
    prepared
        .service
        .sync_restore_conflict_backup(Arc::clone(&prepared.session), listed[0].name.clone())
        .expect("restored");
    assert_eq!(
        prepared.session.vault_name().expect("name"),
        "Fictional earlier copy"
    );
    assert_eq!(session_key(&prepared.session), NEW_KEY);
}

#[test]
fn a_copy_this_vault_key_cannot_open_is_listed_and_never_restored() {
    let prepared = prepared();
    let other = crate::test_support::TestDir::new();
    let created = crate::setup::create_vault(
        other.path("vault.sesame").to_string_lossy().into_owned(),
        "Fictional other vault".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    created
        .session
        .complete_recovery_setup(created.recovery_kit.clone())
        .expect("finished");
    conflict_copy(&prepared.service, &created.session, "Fictional other copy");
    let listed = prepared
        .service
        .sync_list_conflict_backups(Arc::clone(&prepared.session))
        .expect("backups");
    assert_eq!(listed.len(), 1);
    assert!(!listed[0].readable);
    assert_eq!(listed[0].entry_count, 0);
    assert_eq!(listed[0].side, "other-device");
    assert_eq!(listed[0].created_at, "1700000000");
    let before = std::fs::read(prepared.directory.path("vault.sesame")).expect("vault");
    assert!(prepared
        .service
        .sync_restore_conflict_backup(Arc::clone(&prepared.session), listed[0].name.clone())
        .is_err());
    assert_eq!(
        std::fs::read(prepared.directory.path("vault.sesame")).expect("vault"),
        before
    );
    assert_eq!(
        prepared.session.vault_name().expect("name"),
        "Fictional Vault"
    );
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum Activation {
    Accept,
    Busy,
    AcceptAndLoseDeviceKey,
}

struct Interrupted {
    prepared: Prepared,
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    activation: Arc<Mutex<Activation>>,
}

fn interrupted(first: Activation) -> Interrupted {
    let world = KeyWorld::new();
    let keys = world.lock().expect("world").keys.clone();
    let activation = Arc::new(Mutex::new(first));
    let protector = FakeProtector::new();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let activation = Arc::clone(&activation);
        let protector = Arc::clone(&protector);
        move |request| {
            let endpoint = request.endpoint().split('?').next().unwrap_or_default();
            if request.method == "POST" && endpoint == "/v1/sync/activate" {
                match *activation.lock().expect("activation") {
                    Activation::Busy => {
                        return FakeReply::json(503, json!({"error":{"code":"sync_unavailable"}}))
                    }
                    Activation::AcceptAndLoseDeviceKey => protector.invalidate(),
                    Activation::Accept => {}
                }
            }
            world.lock().expect("world").handle(request)
        }
    });
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    Interrupted {
        prepared: Prepared {
            world,
            service,
            session,
            directory,
        },
        server,
        protector,
        activation,
    }
}

fn vault_folder(directory: &crate::test_support::TestDir) -> Vec<(String, Vec<u8>)> {
    let mut files: Vec<(String, Vec<u8>)> = std::fs::read_dir(directory.root())
        .expect("folder")
        .flatten()
        .filter(|entry| entry.path().is_file())
        .map(|entry| {
            (
                entry.file_name().to_string_lossy().into_owned(),
                std::fs::read(entry.path()).expect("file"),
            )
        })
        .collect();
    files.sort();
    files
}

fn journal_pending(service: &Arc<crate::sync::SyncService>) -> bool {
    sesame_sync::rekey_journal::is_pending(&files::journal_path(&inner(service).dir))
}

fn kit_opens(directory: &crate::test_support::TestDir, kit: &str) -> [u8; 32] {
    let opened = VaultLoader::load(
        &std::fs::read(directory.path("vault.sesame")).expect("vault"),
        Credential::RecoveryKit(kit),
    )
    .expect("kit opens the vault");
    let mut key = [0u8; 32];
    key.copy_from_slice(&*opened.key);
    key
}

fn uploads(server: &Arc<FakeServer>) -> usize {
    server
        .requests()
        .iter()
        .filter(|request| request.method == "POST" && request.endpoint() == "/v1/sync/snapshots")
        .count()
}

#[test]
fn a_failed_activation_leaves_the_vault_file_byte_identical() {
    let run = interrupted(Activation::Busy);
    let before = vault_folder(&run.prepared.directory);
    let old_key = run.prepared.world.lock().expect("world").old_key;

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    assert_eq!(result, Err(SyncFailure::TryLater));
    assert_eq!(vault_folder(&run.prepared.directory), before);
    assert_eq!(session_key(&run.prepared.session), old_key);
    assert_eq!(state_of(&run.prepared.service).activated_epoch, 1);
    run.prepared.session.lock();
    let reopened = VaultSession::unlock(
        run.prepared
            .directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("the old password still opens the vault");
    assert_eq!(session_key(&reopened), old_key);
}

#[test]
fn a_phone_whose_key_change_failed_still_asks_for_the_key_and_uploads_nothing() {
    let run = interrupted(Activation::Busy);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec()
        )
        .is_err());

    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(uploads(&run.server), 0);
}

#[test]
fn a_retry_after_a_failed_activation_takes_the_key_without_an_upload() {
    let run = interrupted(Activation::Busy);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec()
        )
        .is_err());
    *run.activation.lock().expect("activation") = Activation::Accept;

    let result = run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("took key");

    assert_eq!(
        kit_opens(&run.prepared.directory, &result.recovery_kit),
        NEW_KEY
    );
    assert_eq!(session_key(&run.prepared.session), NEW_KEY);
    assert!(!journal_pending(&run.prepared.service));
    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(uploads(&run.server), 0);
}

#[test]
fn a_vault_that_cannot_be_written_after_activation_is_unchanged_and_finishes_on_retry() {
    let run = interrupted(Activation::Accept);
    let before = vault_folder(&run.prepared.directory);
    let blocker = run.prepared.directory.path("vault.sesame.prev");
    std::fs::create_dir_all(blocker.join("held")).expect("blocking folder");

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    std::fs::remove_dir_all(&blocker).expect("unblocked");
    assert_eq!(result, Err(SyncFailure::StorageFailed));
    assert_eq!(vault_folder(&run.prepared.directory), before);
    assert!(run.prepared.world.lock().expect("world").activated);
    assert!(journal_pending(&run.prepared.service));
    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(uploads(&run.server), 0);

    let retried = run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("took key");

    assert_eq!(
        run.prepared
            .world
            .lock()
            .expect("world")
            .activation_digests
            .len(),
        1
    );
    assert_eq!(
        kit_opens(&run.prepared.directory, &retried.recovery_kit),
        NEW_KEY
    );
    assert!(!journal_pending(&run.prepared.service));
}

#[test]
fn a_key_change_cut_off_after_the_vault_was_rewritten_returns_the_same_kit_on_retry() {
    let run = interrupted(Activation::AcceptAndLoseDeviceKey);

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    assert!(result.is_err());
    assert_eq!(session_key(&run.prepared.session), NEW_KEY);
    run.protector
        .invalid
        .store(false, std::sync::atomic::Ordering::SeqCst);
    *run.activation.lock().expect("activation") = Activation::Accept;
    assert!(journal_pending(&run.prepared.service));
    let rewritten = std::fs::read(run.prepared.directory.path("vault.sesame")).expect("vault");

    let retried = run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("took key");

    assert_eq!(
        std::fs::read(run.prepared.directory.path("vault.sesame")).expect("vault"),
        rewritten
    );
    assert_eq!(
        kit_opens(&run.prepared.directory, &retried.recovery_kit),
        NEW_KEY
    );
    assert_eq!(state_of(&run.prepared.service).activated_epoch, 2);
    assert!(!journal_pending(&run.prepared.service));
    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(uploads(&run.server), 0);
}

fn cut_off_after_the_vault_was_rewritten() -> Interrupted {
    let run = interrupted(Activation::AcceptAndLoseDeviceKey);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .is_err());
    assert_eq!(session_key(&run.prepared.session), NEW_KEY);
    run.protector
        .invalid
        .store(false, std::sync::atomic::Ordering::SeqCst);
    *run.activation.lock().expect("activation") = Activation::Accept;
    assert!(journal_pending(&run.prepared.service));
    run
}

fn local_sync_files_remain(service: &Arc<crate::sync::SyncService>) -> bool {
    let dir = &inner(service).dir;
    files::connection_path(dir).is_file()
        && files::identity_path(dir).is_file()
        && files::state_path(dir).is_file()
        && journal_pending(service)
}

#[test]
fn resetting_sync_keeps_a_recovery_kit_nobody_has_seen() {
    let run = cut_off_after_the_vault_was_rewritten();
    let requests = run.server.requests().len();

    let reset = run.prepared.service.unlink();

    assert_eq!(reset, Err(SyncFailure::KeyChangeUnfinished));
    assert!(local_sync_files_remain(&run.prepared.service));
    assert_eq!(run.server.requests().len(), requests);
    let finished = run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("finished the key change");
    assert_eq!(
        kit_opens(&run.prepared.directory, &finished.recovery_kit),
        NEW_KEY
    );
    assert!(!journal_pending(&run.prepared.service));
    assert!(run.prepared.service.unlink().is_ok());
}

#[test]
fn leaving_sync_keeps_a_recovery_kit_nobody_has_seen() {
    let run = cut_off_after_the_vault_was_rewritten();
    let requests = run.server.requests().len();

    let left = run.prepared.service.leave(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    assert_eq!(left, Err(SyncFailure::KeyChangeUnfinished));
    assert!(local_sync_files_remain(&run.prepared.service));
    assert_eq!(run.server.requests().len(), requests);
    let finished = run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("finished the key change");
    assert_eq!(
        kit_opens(&run.prepared.directory, &finished.recovery_kit),
        NEW_KEY
    );
}

#[test]
fn a_restarted_app_still_holds_the_kit_and_finishes_the_key_change() {
    let run = cut_off_after_the_vault_was_rewritten();
    let keys = run.prepared.world.lock().expect("world").keys.clone();
    let restarted = SyncService::build(
        inner(&run.prepared.service)
            .dir
            .to_string_lossy()
            .into_owned(),
        "0.1.0".to_string(),
        super::fake::OFFICIAL_URL.to_string(),
        keys.public_key(),
        Arc::clone(&run.server) as Arc<dyn SyncTransport>,
        Arc::clone(&run.protector) as Arc<dyn SyncDeviceProtector>,
        RecordingPause::new(),
    )
    .expect("restarted");

    assert_eq!(restarted.unlink(), Err(SyncFailure::KeyChangeUnfinished));
    assert_eq!(
        restarted.leave(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec()
        ),
        Err(SyncFailure::KeyChangeUnfinished)
    );
    assert!(local_sync_files_remain(&restarted));
    let status = restarted
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
    let finished = restarted
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("finished the key change");
    assert_eq!(
        kit_opens(&run.prepared.directory, &finished.recovery_kit),
        NEW_KEY
    );
    assert!(!journal_pending(&restarted));
}

#[test]
fn a_kit_that_can_no_longer_be_read_is_not_held_back() {
    let run = interrupted(Activation::AcceptAndLoseDeviceKey);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .is_err());
    assert!(journal_pending(&run.prepared.service));

    assert_eq!(
        crate::sync::key::refuse_while_kit_unseen(inner(&run.prepared.service)),
        Ok(())
    );
}

#[test]
fn a_key_change_still_waiting_for_the_server_keeps_its_kit_too() {
    let run = interrupted(Activation::Busy);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .is_err());
    assert!(journal_pending(&run.prepared.service));
    assert_ne!(session_key(&run.prepared.session), NEW_KEY);

    assert_eq!(
        run.prepared.service.unlink(),
        Err(SyncFailure::KeyChangeUnfinished)
    );
}

#[test]
fn a_wrong_master_password_saves_no_key_change() {
    let prepared = prepared();
    let before = vault_folder(&prepared.directory);
    assert!(prepared
        .service
        .sync_take_new_key(
            Arc::clone(&prepared.session),
            b"fictional-wrong-password-00".to_vec()
        )
        .is_err());
    assert!(!journal_pending(&prepared.service));
    assert_eq!(vault_folder(&prepared.directory), before);
}
