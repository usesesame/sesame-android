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
use crate::test_support::{fixture_key, fixture_payload};

const ACCEPTED_AT: &str = "2026-01-01T00:00:00Z";
const ACCEPTED_UNIX: u64 = 1_767_225_600;
const NEW_KEY: [u8; 32] = [9u8; 32];

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ActivateRequest {
    package_digest: String,
}

#[derive(Deserialize)]
struct RotateRequest {
    entry: DeviceListEntry,
    packages: Vec<KeyPackageV3>,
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
    creator: DeviceIdentity,
    removed: DeviceIdentity,
    later: Vec<(Header, String)>,
    checkpoints: Vec<sesame_sync::checkpoint::Checkpoint>,
    reported_activated: Option<u64>,
    reported_vault_epoch: Option<u64>,
    hide_entries_from_once: Option<u64>,
    conflict_next_upload: bool,
    winner_next_upload: Option<(Header, String)>,
    rotated_packages: Vec<KeyPackageV3>,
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
            creator,
            removed,
            later: Vec::new(),
            checkpoints: Vec::new(),
            reported_activated: None,
            reported_vault_epoch: None,
            hide_entries_from_once: None,
            conflict_next_upload: false,
            winner_next_upload: None,
            rotated_packages: Vec::new(),
        }))
    }

    fn newest(&self) -> (&Header, &String) {
        self.later
            .last()
            .map_or((&self.header, &self.ciphertext), |(header, ciphertext)| {
                (header, ciphertext)
            })
    }

    fn state(&self) -> FakeReply {
        FakeReply::json(
            200,
            json!({
                "vaultId": self.vault_id,
                "vaultEpoch": self.reported_vault_epoch.unwrap_or(self.package.vault_epoch),
                "currentRevision": self.newest().0.revision,
                "deviceState": "approved",
                "activatedEpoch": self.reported_activated.unwrap_or(
                    if self.activated { self.package.vault_epoch } else { 1 }
                ),
                "deviceId": self.phone.device_id,
            }),
        )
    }

    fn served(&self, header: &Header) -> serde_json::Value {
        let mut value = serde_json::to_value(header).expect("header");
        value["digest"] = json!(header.digest());
        value["receipt"] = json!(self.keys.receipt(header, ACCEPTED_UNIX));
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

    fn rotate(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: RotateRequest = serde_json::from_slice(&request.body).expect("rotate");
        assert!(
            self.activated,
            "the server refuses a device that did not activate"
        );
        assert_eq!(body.entry.kind, sesame_sync::devicelist::ENTRY_ROTATE);
        let mut list = DeviceList::verify(&self.entries).expect("list");
        list.extend(&body.entry)
            .expect("the rotation follows the list");
        self.reported_activated = Some(body.entry.epoch_after);
        self.reported_vault_epoch = Some(body.entry.epoch_after);
        self.entries.push(body.entry);
        self.rotated_packages = body.packages;
        FakeReply::empty(204)
    }

    fn accept_upload(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: serde_json::Value = serde_json::from_slice(&request.body).expect("upload body");
        let header: Header = serde_json::from_value(body["header"].clone()).expect("header");
        let ciphertext = body["ciphertext"].as_str().expect("ciphertext").to_string();
        if let Some(winner) = self.winner_next_upload.take() {
            self.later.push(winner);
            return FakeReply::json(409, json!({"error":{"code":"sync_conflict"}}));
        }
        if std::mem::take(&mut self.conflict_next_upload)
            || header.previous_digest != self.newest().0.digest()
        {
            return FakeReply::json(409, json!({"error":{"code":"sync_conflict"}}));
        }
        let accepted = json!({
            "revision": header.revision,
            "digest": header.digest(),
            "receipt": self.keys.receipt(&header, ACCEPTED_UNIX),
            "acceptedAt": ACCEPTED_AT,
        });
        self.later.push((header, ciphertext));
        FakeReply::json(201, accepted)
    }

    fn handle(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let endpoint = request.endpoint().split('?').next().unwrap_or_default();
        match (request.method.as_str(), endpoint) {
            ("GET", "/v1/capabilities") => FakeReply::bytes(200, self.keys.capabilities(None)),
            ("POST", "/v1/desktop/link") => super::fake::link_response("Android phone"),
            ("GET", "/v1/sync/checkpoints") => {
                FakeReply::json(200, json!({ "checkpoints": self.checkpoints }))
            }
            ("POST", "/v1/sync/checkpoints") => FakeReply::empty(204),
            ("POST", "/v1/sync/devices/remove") => {
                let body: serde_json::Value =
                    serde_json::from_slice(&request.body).expect("remove");
                let entry: DeviceListEntry =
                    serde_json::from_value(body["entry"].clone()).expect("entry");
                assert_eq!(entry.kind, sesame_sync::devicelist::ENTRY_REMOVE);
                assert_eq!(entry.subject_device_id, self.phone.device_id);
                FakeReply::empty(204)
            }
            ("POST", "/v1/sync/devices/rotate") => self.rotate(request),
            ("GET", "/v1/sync/state") => self.state(),
            ("GET", "/v1/sync/device-list") => {
                let after = query_number(request.endpoint(), "after");
                let hidden = self.hide_entries_from_once.take().unwrap_or(u64::MAX);
                let entries: Vec<&DeviceListEntry> = self
                    .entries
                    .iter()
                    .filter(|entry| entry.index > after && entry.index < hidden)
                    .collect();
                FakeReply::json(200, json!({"entries": entries}))
            }
            ("GET", "/v1/sync/headers") => {
                let after = query_number(request.endpoint(), "after");
                let headers: Vec<serde_json::Value> = std::iter::once(&self.header)
                    .chain(self.later.iter().map(|(header, _)| header))
                    .filter(|header| header.revision > after)
                    .map(|header| self.served(header))
                    .collect();
                FakeReply::json(200, json!({ "headers": headers }))
            }
            ("GET", "/v1/sync/snapshot") => {
                let (header, ciphertext) = self.newest();
                FakeReply::json(
                    200,
                    json!({
                        "header": header,
                        "acceptedAt": ACCEPTED_AT,
                        "ciphertext": ciphertext,
                    }),
                )
            }
            ("GET", "/v1/sync/key-package") => {
                FakeReply::json(200, json!({"package": self.package}))
            }
            ("POST", "/v1/sync/activate") => self.activate(request),
            ("POST", "/v1/sync/snapshots") => self.accept_upload(request),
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
        .save_sealed(
            &files::identity_path(&inner(service).dir),
            &adapter,
            &world.old_key,
        )
        .expect("identity");
    sesame_sync::identity::pin_list(
        &files::identity_path(&inner(service).dir),
        &adapter,
        &world.old_key,
        &DeviceList::verify(&world.entries).expect("list"),
    )
    .expect("pinned");
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(service).dir),
        &state,
        &adapter,
    )
    .expect("state");
    crate::sync::key_check::record(inner(service), &world.vault_id, 1, &world.old_key)
        .expect("key check");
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
                    Activation::AcceptAndLoseDeviceKey => protector.fail_after_protecting(2),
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
    assert!(journal_pending(&run.prepared.service));
    assert_eq!(uploads(&run.server), 0);
    confirm_kit(&run.prepared.service, &run.prepared.session);
    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(uploads(&run.server), 1);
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
    assert!(journal_pending(&run.prepared.service));
    confirm_kit(&run.prepared.service, &run.prepared.session);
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
    assert!(journal_pending(&run.prepared.service));
    assert_eq!(uploads(&run.server), 0);
    confirm_kit(&run.prepared.service, &run.prepared.session);
    let status = run
        .prepared
        .service
        .sync_now(Arc::clone(&run.prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(uploads(&run.server), 1);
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

fn confirm_kit(service: &Arc<crate::sync::SyncService>, session: &Arc<VaultSession>) {
    service
        .sync_acknowledge_recovery_kit(Arc::clone(session))
        .expect("kit confirmed");
    assert!(!journal_pending(service));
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
    assert!(journal_pending(&run.prepared.service));
    confirm_kit(&run.prepared.service, &run.prepared.session);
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
    assert!(journal_pending(&restarted));
    confirm_kit(&restarted, &run.prepared.session);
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

fn restarted(
    service: &Arc<crate::sync::SyncService>,
    server: &Arc<FakeServer>,
    protector: &Arc<FakeProtector>,
    world: &Arc<Mutex<KeyWorld>>,
) -> Arc<crate::sync::SyncService> {
    let keys = world.lock().expect("world").keys.clone();
    crate::sync::SyncService::build(
        inner(service).dir.to_string_lossy().into_owned(),
        "0.1.0".to_string(),
        super::fake::OFFICIAL_URL.to_string(),
        keys.public_key(),
        Arc::clone(server) as Arc<dyn crate::sync::SyncTransport>,
        Arc::clone(protector) as Arc<dyn crate::sync::SyncDeviceProtector>,
        RecordingPause::new(),
    )
    .expect("service after a restart")
}

fn reopen(
    directory: &crate::test_support::TestDir,
    service: &Arc<crate::sync::SyncService>,
) -> Arc<VaultSession> {
    VaultSession::unlock_with_sync(
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
        Arc::clone(service),
    )
    .expect("unlocked with Sync")
}

fn rename(session: &Arc<VaultSession>, name: &str) {
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = name.to_string();
            core.commit(changed)
        })
        .expect("edit");
}

fn keep_copy(directory: &crate::test_support::TestDir) -> String {
    let backups = directory.path("backups");
    std::fs::create_dir_all(&backups).expect("backups");
    let name = "sesame-before-restore-1700000000-fictional.sesame".to_string();
    std::fs::copy(directory.path("vault.sesame"), backups.join(&name)).expect("copy");
    name
}

fn file_key(path: &std::path::Path) -> [u8; 32] {
    let opened = VaultLoader::load(
        &std::fs::read(path).expect("vault"),
        Credential::MasterPassword(PASSWORD),
    )
    .expect("opens with the master password");
    let mut key = [0u8; 32];
    key.copy_from_slice(&*opened.key);
    key
}

fn snapshots_sealed_with(server: &Arc<FakeServer>, after: usize, key: &[u8; 32]) -> Vec<bool> {
    server.requests()[after..]
        .iter()
        .filter(|request| request.method == "POST" && request.endpoint() == "/v1/sync/snapshots")
        .map(|request| {
            let body: serde_json::Value = serde_json::from_slice(&request.body).expect("body");
            let header: Header = serde_json::from_value(body["header"].clone()).expect("header");
            let blob = sesame_core::types::CipherBlob {
                nonce: header.nonce.clone(),
                ciphertext: body["ciphertext"].as_str().expect("ciphertext").to_string(),
            };
            VaultLoader::open_snapshot(header.version, key, &blob, &header.aad()).is_ok()
        })
        .collect()
}

struct KeyChanged {
    world: Arc<Mutex<KeyWorld>>,
    service: Arc<crate::sync::SyncService>,
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    session: Arc<VaultSession>,
    directory: crate::test_support::TestDir,
    copy: String,
    before_change: Vec<u8>,
}

fn key_changed_with_a_copy_from_before(attach_sync: bool) -> KeyChanged {
    let world = KeyWorld::new();
    let (service, server, protector) = key_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (unlocked, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&unlocked),
    );
    let session = if attach_sync {
        unlocked.lock();
        reopen(&directory, &service)
    } else {
        unlocked
    };
    rename(&session, "Fictional vault before the key change");
    let copy = keep_copy(&directory);
    let before_change = std::fs::read(directory.path("vault.sesame")).expect("vault");
    service
        .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("key taken");
    assert_eq!(session_key(&session), NEW_KEY);
    rename(&session, "Fictional vault after the key change");
    KeyChanged {
        world,
        service,
        server,
        protector,
        session,
        directory,
        copy,
        before_change,
    }
}

fn restore_copy(run: &KeyChanged) -> crate::backups::ReplaceOutcome {
    let inspection = run
        .session
        .inspect_safety_copy(run.copy.clone(), PASSWORD.as_bytes().to_vec())
        .expect("inspected");
    assert_eq!(
        inspection.case,
        crate::backups::ReplaceCase::SameVaultChangedOnPhone
    );
    run.session
        .replace_from_backup(inspection.token, inspection.case)
        .expect("replaced")
}

#[test]
fn restoring_a_copy_from_before_the_key_change_reseals_it_under_the_new_key() {
    let run = key_changed_with_a_copy_from_before(true);

    let outcome = restore_copy(&run);

    assert_eq!(file_key(&run.directory.path("vault.sesame")), NEW_KEY);
    let restored = reopen(&run.directory, &run.service);
    assert_eq!(
        restored.vault_name().expect("name"),
        "Fictional vault before the key change"
    );
    let safety = run.directory.path("backups").join(&outcome.safety_copy);
    assert_eq!(file_key(&safety), NEW_KEY);
    let kept = VaultLoader::load(
        &std::fs::read(&safety).expect("safety copy"),
        Credential::MasterPassword(PASSWORD),
    )
    .expect("safety copy opens");
    assert_eq!(
        kept.payload.vault_name,
        "Fictional vault after the key change"
    );
}

#[test]
fn a_resealed_copy_is_uploaded_under_the_new_key_after_a_restart() {
    let run = key_changed_with_a_copy_from_before(true);
    restore_copy(&run);
    let service = restarted(&run.service, &run.server, &run.protector, &run.world);
    let session = reopen(&run.directory, &service);
    rename(&session, "Fictional edit after restoring");
    confirm_kit(&service, &session);
    let before = run.server.requests().len();

    let _ = service.sync_now(Arc::clone(&session));

    assert_eq!(
        snapshots_sealed_with(&run.server, before, &NEW_KEY),
        vec![true]
    );
    let old_key = run.world.lock().expect("world").old_key;
    assert_eq!(
        snapshots_sealed_with(&run.server, before, &old_key),
        vec![false]
    );
}

#[test]
fn a_copy_from_before_the_key_change_restored_without_sync_pauses_sync_after_a_restart() {
    let run = key_changed_with_a_copy_from_before(false);
    restore_copy(&run);
    let old_key = run.world.lock().expect("world").old_key;
    assert_eq!(file_key(&run.directory.path("vault.sesame")), old_key);
    let state_before = state_of(&run.service);
    let service = restarted(&run.service, &run.server, &run.protector, &run.world);
    let session = reopen(&run.directory, &service);
    rename(&session, "Fictional edit after restoring");
    let before = run.server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherKey);
    assert_eq!(
        status.alarm.as_deref(),
        Some(crate::sync::SYNC_OTHER_KEY_MESSAGE)
    );
    assert!(snapshots_sealed_with(&run.server, before, &old_key).is_empty());
    assert!(!run.server.requests()[before..]
        .iter()
        .any(|request| request.endpoint().starts_with("/v1/sync/")));
    assert_eq!(state_of(&service), state_before);
}

#[test]
fn a_previous_vault_file_from_before_the_key_change_put_back_pauses_sync() {
    let run = key_changed_with_a_copy_from_before(true);
    let previous = run.directory.path("vault.sesame.prev");
    assert_eq!(file_key(&previous), NEW_KEY);
    std::fs::write(&previous, &run.before_change).expect("older previous file");
    run.session.lock();
    std::fs::copy(&previous, run.directory.path("vault.sesame")).expect("put back");
    let service = restarted(&run.service, &run.server, &run.protector, &run.world);
    let session = reopen(&run.directory, &service);
    rename(&session, "Fictional edit after putting the old file back");
    let before = run.server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherKey);
    let old_key = run.world.lock().expect("world").old_key;
    assert!(snapshots_sealed_with(&run.server, before, &old_key).is_empty());
}

#[test]
fn a_conflict_copy_restored_after_the_key_change_is_uploaded_under_the_new_key() {
    let world = KeyWorld::new();
    let (service, server, _protector) = key_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    conflict_copy(&service, &session, "Fictional conflict copy");
    service
        .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("key taken");
    confirm_kit(&service, &session);
    let listed = service
        .sync_list_conflict_backups(Arc::clone(&session))
        .expect("backups");
    service
        .sync_restore_conflict_backup(Arc::clone(&session), listed[0].name.clone())
        .expect("restored");
    let before = server.requests().len();

    let _ = service.sync_now(Arc::clone(&session));

    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional conflict copy"
    );
    assert_eq!(snapshots_sealed_with(&server, before, &NEW_KEY), vec![true]);
}

#[test]
fn resetting_sync_is_allowed_while_the_vault_was_never_rewritten() {
    let run = interrupted(Activation::Busy);
    let old_key = run.prepared.world.lock().expect("world").old_key;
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
        file_key(&run.prepared.directory.path("vault.sesame")),
        old_key
    );

    let reset = run.prepared.service.unlink();

    assert!(
        reset.is_ok(),
        "the vault file still opens with the old password and kit, so no kit is unseen, yet Reset Sync returned {reset:?}"
    );
}

#[test]
fn a_removed_phone_with_a_pending_key_change_can_reset_sync() {
    let world = KeyWorld::new();
    let keys = world.lock().expect("world").keys.clone();
    let busy = Arc::new(std::sync::atomic::AtomicBool::new(true));
    let removed = Arc::new(std::sync::atomic::AtomicBool::new(false));
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let busy = Arc::clone(&busy);
        let removed = Arc::clone(&removed);
        move |request| {
            let endpoint = request.endpoint().split('?').next().unwrap_or_default();
            if request.method == "POST"
                && endpoint == "/v1/sync/activate"
                && busy.load(std::sync::atomic::Ordering::SeqCst)
            {
                return FakeReply::json(503, json!({"error":{"code":"sync_unavailable"}}));
            }
            let reply = world.lock().expect("world").handle(request);
            if removed.load(std::sync::atomic::Ordering::SeqCst)
                && request.method == "GET"
                && endpoint == "/v1/sync/state"
            {
                let mut body: serde_json::Value =
                    serde_json::from_slice(&reply.body).expect("state body");
                body["deviceState"] = json!("removed");
                return FakeReply::json(reply.status, body);
            }
            reply
        }
    });
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
        RecordingPause::new(),
        &keys,
    );
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    assert!(service
        .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .is_err());
    assert!(journal_pending(&service));
    removed.store(true, std::sync::atomic::Ordering::SeqCst);

    let taken = service.sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec());
    assert!(
        matches!(taken, Err(SyncFailure::IdentityLost)),
        "setup: a removed phone cannot take the key"
    );
    let reset = service.unlink();

    assert!(
        reset.is_ok(),
        "this phone can neither take the key nor remove Sync, Reset Sync returned {reset:?}"
    );
}

#[test]
fn a_vault_that_could_not_be_rewritten_does_not_hold_back_reset() {
    let run = interrupted(Activation::Accept);
    let blocker = run.prepared.directory.path("vault.sesame.prev");
    std::fs::create_dir_all(blocker.join("held")).expect("blocking folder");
    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );
    std::fs::remove_dir_all(&blocker).expect("unblocked");
    assert_eq!(result, Err(SyncFailure::StorageFailed));
    assert!(journal_pending(&run.prepared.service));

    assert!(run.prepared.service.unlink().is_ok());
    assert!(!journal_pending(&run.prepared.service));
}

fn read_only_conflict_folder(prepared: &Prepared) -> Option<std::path::PathBuf> {
    use std::os::unix::fs::PermissionsExt;
    conflict_copy(
        &prepared.service,
        &prepared.session,
        "Fictional earlier copy",
    );
    let directory = sesame_sync::conflict_backup::backup_dir(&inner(&prepared.service).dir);
    std::fs::set_permissions(&directory, std::fs::Permissions::from_mode(0o555))
        .expect("read only folder");
    let check = directory.join("writable-check");
    if std::fs::write(&check, b"x").is_ok() {
        let _ = std::fs::remove_file(&check);
        std::fs::set_permissions(&directory, std::fs::Permissions::from_mode(0o755))
            .expect("writable again");
        return None;
    }
    Some(directory)
}

fn writable_again(directory: &std::path::Path) {
    use std::os::unix::fs::PermissionsExt;
    std::fs::set_permissions(directory, std::fs::Permissions::from_mode(0o755))
        .expect("writable again");
}

#[test]
fn conflict_copies_that_could_not_be_resealed_are_resealed_when_listed_again() {
    let prepared = prepared();
    let Some(directory) = read_only_conflict_folder(&prepared) else {
        return;
    };

    let taken = prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec());
    writable_again(&directory);

    assert!(taken.is_ok(), "the key change itself succeeds");
    let listed = prepared
        .service
        .sync_list_conflict_backups(Arc::clone(&prepared.session))
        .expect("backups");
    assert_eq!(listed.len(), 1);
    assert!(
        listed[0].readable,
        "the copy was not resealed and the app lists it as unreadable"
    );
}

#[test]
fn a_conflict_copy_that_could_not_be_resealed_is_resealed_on_the_next_unlock() {
    let prepared = prepared();
    let Some(directory) = read_only_conflict_folder(&prepared) else {
        return;
    };
    assert!(prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .is_ok());
    writable_again(&directory);
    assert!(sesame_sync::conflict_backup::list(&directory, &NEW_KEY).is_empty());
    prepared.session.lock();

    let _unlocked = reopen(&prepared.directory, &prepared.service);

    assert_eq!(
        sesame_sync::conflict_backup::list(&directory, &NEW_KEY).len(),
        1
    );
    assert!(!crate::sync::reseal::reseal_path(&inner(&prepared.service).dir).exists());
}

#[test]
fn nothing_is_kept_for_resealing_once_every_conflict_copy_is_resealed() {
    let prepared = prepared();
    conflict_copy(
        &prepared.service,
        &prepared.session,
        "Fictional earlier copy",
    );

    prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");

    assert!(!crate::sync::reseal::reseal_path(&inner(&prepared.service).dir).exists());
}

#[test]
fn the_old_key_kept_for_resealing_goes_when_sync_is_reset() {
    let prepared = prepared();
    let Some(directory) = read_only_conflict_folder(&prepared) else {
        return;
    };
    assert!(prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .is_ok());
    writable_again(&directory);
    let kept = crate::sync::reseal::reseal_path(&inner(&prepared.service).dir);
    assert!(kept.exists());
    confirm_kit(&prepared.service, &prepared.session);

    assert!(prepared.service.unlink().is_ok());

    assert!(!kept.exists());
}

#[test]
fn a_journal_that_no_longer_matches_is_kept_while_its_kit_is_unseen() {
    let run = cut_off_after_the_vault_was_rewritten();
    let dir = inner(&run.prepared.service).dir.clone();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(&run.prepared.service).protector));
    let mut journal = sesame_sync::rekey_journal::Journal::load_sealed_with(
        &files::journal_path(&dir),
        &adapter,
        &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
    )
    .expect("journal");
    let kit = journal.recovery_kit().expect("kit");
    assert_eq!(kit_opens(&run.prepared.directory, &kit), NEW_KEY);
    journal.epoch_after += 1;
    journal
        .save_sealed_with(
            &files::journal_path(&dir),
            &adapter,
            &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
        )
        .expect("journal that no longer matches the device list");
    run.prepared.world.lock().expect("world").package.signature = "AAAA".to_string();

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    assert!(result.is_err(), "setup: the replacement package is refused");
    assert_eq!(
        kit_opens(&run.prepared.directory, &kit),
        NEW_KEY,
        "setup: the vault file still holds the kit nobody has seen"
    );
    assert!(
        journal_pending(&run.prepared.service),
        "the journal was deleted before a replacement kit existed, so the kit that now opens the vault is gone"
    );
}

fn waiting_kit(
    service: &Arc<crate::sync::SyncService>,
    session: &Arc<VaultSession>,
) -> Option<crate::sync::SyncTakeKeyResult> {
    service
        .sync_pending_recovery_kit(Arc::clone(session))
        .expect("pending kit check")
}

#[test]
fn a_new_kit_stays_in_the_journal_until_the_app_confirms_it_was_shown() {
    let prepared = prepared();
    let taken = prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");

    assert!(journal_pending(&prepared.service));
    let waiting = waiting_kit(&prepared.service, &prepared.session).expect("kit waits");
    assert_eq!(waiting.recovery_kit, taken.recovery_kit);
    assert_eq!(waiting.vault_epoch, 2);
    let status = prepared
        .service
        .sync_now(Arc::clone(&prepared.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert!(journal_pending(&prepared.service));

    confirm_kit(&prepared.service, &prepared.session);

    assert!(waiting_kit(&prepared.service, &prepared.session).is_none());
}

#[test]
fn a_kit_nobody_confirmed_comes_back_after_the_app_restarts_and_unlocks() {
    let run = key_changed_with_a_copy_from_before(true);
    let service = restarted(&run.service, &run.server, &run.protector, &run.world);
    run.session.lock();
    let session = reopen(&run.directory, &service);

    let waiting = waiting_kit(&service, &session).expect("kit waits");

    assert_eq!(kit_opens(&run.directory, &waiting.recovery_kit), NEW_KEY);
    confirm_kit(&service, &session);
    assert!(waiting_kit(&service, &session).is_none());
}

#[test]
fn resetting_sync_is_refused_until_the_kit_was_confirmed() {
    let prepared = prepared();
    prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");

    assert_eq!(
        prepared.service.unlink(),
        Err(SyncFailure::KeyChangeUnfinished)
    );
    assert!(local_sync_files_remain(&prepared.service));

    confirm_kit(&prepared.service, &prepared.session);

    assert!(prepared.service.unlink().is_ok());
}

#[test]
fn a_kit_the_vault_does_not_hold_yet_cannot_be_confirmed() {
    let run = interrupted(Activation::Busy);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .is_err());

    assert!(waiting_kit(&run.prepared.service, &run.prepared.session).is_none());
    assert_eq!(
        run.prepared
            .service
            .sync_acknowledge_recovery_kit(Arc::clone(&run.prepared.session)),
        Err(SyncFailure::KeyChangeUnfinished)
    );
    assert!(journal_pending(&run.prepared.service));
}

#[test]
fn a_kit_cut_off_after_the_vault_was_rewritten_is_shown_again_without_the_server() {
    let run = cut_off_after_the_vault_was_rewritten();
    let requests = run.server.requests().len();

    let waiting = waiting_kit(&run.prepared.service, &run.prepared.session).expect("kit waits");

    assert_eq!(
        kit_opens(&run.prepared.directory, &waiting.recovery_kit),
        NEW_KEY
    );
    assert_eq!(run.server.requests().len(), requests);
    confirm_kit(&run.prepared.service, &run.prepared.session);
    assert!(run.prepared.service.unlink().is_ok());
}

#[test]
fn the_other_key_message_says_a_restore_replaces_the_whole_vault() {
    let message = crate::sync::SYNC_OTHER_KEY_MESSAGE;

    assert!(message.contains("replaces the whole vault on this phone"));
    assert!(message.contains("does not add its items to the joined vault"));
    assert!(message.contains("replaces the vault on the other devices"));
    assert!(!message.contains("bring its items back"));
    assert_eq!(SyncFailure::OtherKey.to_string(), message);
}

#[test]
fn a_lock_during_the_activation_does_not_block_reset_sync_while_the_vault_is_unchanged() {
    let world = KeyWorld::new();
    let keys = world.lock().expect("world").keys.clone();
    let old_key = world.lock().expect("world").old_key;
    let held: Arc<Mutex<Option<Arc<VaultSession>>>> = Arc::new(Mutex::new(None));
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let held = Arc::clone(&held);
        move |request| {
            let endpoint = request.endpoint().split('?').next().unwrap_or_default();
            if request.method == "POST" && endpoint == "/v1/sync/activate" {
                if let Some(session) = held.lock().expect("held").take() {
                    session.lock();
                }
            }
            world.lock().expect("world").handle(request)
        }
    });
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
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
    *held.lock().expect("held") = Some(Arc::clone(&session));

    let taken = service.sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec());

    assert!(taken.is_err(), "setup: the lock stops the key change");
    assert!(
        world.lock().expect("world").activated,
        "setup: the server accepted the activation"
    );
    assert!(journal_pending(&service), "setup: the journal is pending");
    assert_eq!(
        file_key(&directory.path("vault.sesame")),
        old_key,
        "setup: the vault file was never rewritten"
    );
    let reset = service.unlink();
    assert!(
        reset.is_ok(),
        "no kit is in the vault file, yet Reset Sync returned {reset:?}"
    );
}

#[test]
fn a_join_kit_file_the_vault_does_not_hold_does_not_block_reset_sync() {
    let prepared = prepared();
    crate::sync::join_kit::remember(
        inner(&prepared.service),
        "FICTIONAL-KIT-THE-VAULT-DOES-NOT-HOLD",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    assert!(
        waiting_kit(&prepared.service, &prepared.session).is_none(),
        "setup: the vault does not open with that kit, so nothing can be shown"
    );

    let reset = prepared.service.unlink();

    assert!(
        reset.is_ok(),
        "nothing can be shown and no kit is in the vault, yet Reset Sync returned {reset:?}"
    );
}

struct NextChange {
    run: Interrupted,
    first_kit: String,
    result: Result<crate::sync::SyncTakeKeyResult, SyncFailure>,
}

fn next_key_change_while_a_kit_waits() -> NextChange {
    let run = cut_off_after_the_vault_was_rewritten();
    let dir = inner(&run.prepared.service).dir.clone();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(&run.prepared.service).protector));
    let mut journal = sesame_sync::rekey_journal::Journal::load_sealed_with(
        &files::journal_path(&dir),
        &adapter,
        &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
    )
    .expect("journal");
    let first_kit = journal.recovery_kit().expect("kit");
    assert_eq!(kit_opens(&run.prepared.directory, &first_kit), NEW_KEY);
    journal.epoch_after += 1;
    journal
        .save_sealed_with(
            &files::journal_path(&dir),
            &adapter,
            &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
        )
        .expect("journal that no longer matches the device list");
    run.prepared.world.lock().expect("world").activated = false;
    *run.activation.lock().expect("activation") = Activation::Busy;

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    NextChange {
        run,
        first_kit,
        result,
    }
}

#[test]
fn a_waiting_kit_is_not_overwritten_by_the_journal_of_the_next_key_change() {
    let next = next_key_change_while_a_kit_waits();
    let run = next.run;
    let dir = inner(&run.prepared.service).dir.clone();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(&run.prepared.service).protector));

    assert!(
        next.result.is_err(),
        "setup: the next key change is refused"
    );
    assert_eq!(
        kit_opens(&run.prepared.directory, &next.first_kit),
        NEW_KEY,
        "setup: the vault file still holds the first kit"
    );
    let kept = sesame_sync::rekey_journal::Journal::load_sealed_with(
        &files::journal_path(&dir),
        &adapter,
        &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
    )
    .expect("journal after the refused change");
    assert_eq!(
        kept.recovery_kit().as_deref(),
        Some(next.first_kit.as_str()),
        "the journal now holds another kit and the kit that opens the vault is no longer on disk"
    );
}

#[test]
fn the_next_key_change_is_refused_as_unfinished_while_a_kit_waits() {
    let next = next_key_change_while_a_kit_waits();

    assert_eq!(next.result.err(), Some(SyncFailure::KeyChangeUnfinished));
    let waiting = waiting_kit(&next.run.prepared.service, &next.run.prepared.session)
        .expect("the waiting kit can still be shown");
    assert_eq!(waiting.recovery_kit, next.first_kit);
}

#[test]
fn a_join_kit_file_the_vault_does_not_hold_is_removed_by_the_reset_check() {
    let prepared = prepared();
    crate::sync::join_kit::remember(
        inner(&prepared.service),
        "FICTIONAL-KIT-THE-VAULT-DOES-NOT-HOLD",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    assert!(waiting_kit(&prepared.service, &prepared.session).is_none());

    assert_eq!(
        crate::sync::key::refuse_while_kit_unseen(inner(&prepared.service)),
        Ok(())
    );

    assert!(crate::sync::join_kit::load(
        inner(&prepared.service),
        &crate::sync::sealing::session_key(&prepared.session).expect("key")
    )
    .is_none());
}

#[test]
fn leaving_sync_is_allowed_with_a_join_kit_file_the_vault_does_not_hold() {
    let prepared = prepared();
    crate::sync::join_kit::remember(
        inner(&prepared.service),
        "FICTIONAL-KIT-THE-VAULT-DOES-NOT-HOLD",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    assert!(waiting_kit(&prepared.service, &prepared.session).is_none());

    let left = prepared
        .service
        .leave(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec());

    assert_ne!(
        left,
        Err(SyncFailure::KeyChangeUnfinished),
        "nothing can be shown and no kit is in the vault"
    );
}

#[test]
fn a_key_change_after_an_unconfirmed_join_leaves_no_join_kit_behind() {
    let prepared = prepared();
    crate::sync::join_kit::remember(
        inner(&prepared.service),
        "FICTIONAL-KIT-OF-AN-EARLIER-JOIN",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    crate::sync::join_kit::mark_written(inner(&prepared.service)).expect("marked");

    prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took key");

    assert!(crate::sync::join_kit::load(
        inner(&prepared.service),
        &crate::sync::sealing::session_key(&prepared.session).expect("key")
    )
    .is_none());
    prepared
        .service
        .sync_acknowledge_recovery_kit(Arc::clone(&prepared.session))
        .expect("confirmed");
    assert!(prepared.service.unlink().is_ok());
}

#[test]
fn a_join_kit_file_the_vault_may_hold_still_blocks_reset_sync() {
    let prepared = prepared();
    crate::sync::join_kit::remember(
        inner(&prepared.service),
        "FICTIONAL-KIT-IN-THE-VAULT",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    crate::sync::join_kit::mark_written(inner(&prepared.service)).expect("marked");

    assert_eq!(
        prepared.service.unlink(),
        Err(SyncFailure::KeyChangeUnfinished)
    );
    assert!(crate::sync::join_kit::load(
        inner(&prepared.service),
        &crate::sync::sealing::session_key(&prepared.session).expect("key")
    )
    .is_some());
}

#[test]
fn a_marker_left_by_a_kill_before_the_rewrite_is_cleared_once_the_unlocked_vault_disproves_it() {
    let run = interrupted(Activation::Busy);
    let old_key = run.prepared.world.lock().expect("world").old_key;
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .is_err());
    let dir = inner(&run.prepared.service).dir.clone();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(&run.prepared.service).protector));
    let journal = sesame_sync::rekey_journal::Journal::load_sealed_with(
        &files::journal_path(&dir),
        &adapter,
        &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
    )
    .expect("journal");
    files::mark_kit_written(
        inner(&run.prepared.service),
        journal.package_digest.as_deref().expect("digest"),
    )
    .expect("marker");
    assert_eq!(
        file_key(&run.prepared.directory.path("vault.sesame")),
        old_key
    );
    assert!(matches!(
        run.prepared.service.unlink(),
        Err(SyncFailure::KeyChangeUnfinished)
    ));

    assert!(waiting_kit(&run.prepared.service, &run.prepared.session).is_none());

    assert!(run.prepared.service.unlink().is_ok());
}

#[test]
fn a_join_kit_flag_left_by_a_kill_before_the_rewrite_is_cleared_once_the_unlocked_vault_disproves_it(
) {
    let prepared = prepared();
    let service_inner = inner(&prepared.service);
    crate::sync::join_kit::remember(
        service_inner,
        "FICTIONAL-KIT-THE-VAULT-DOES-NOT-HOLD",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    crate::sync::join_kit::mark_written(service_inner).expect("marked");
    assert!(matches!(
        prepared.service.unlink(),
        Err(SyncFailure::KeyChangeUnfinished)
    ));

    assert!(waiting_kit(&prepared.service, &prepared.session).is_none());

    assert!(prepared.service.unlink().is_ok());
    assert!(!crate::sync::join_kit::join_kit_path(&service_inner.dir).exists());
}

#[test]
fn a_join_retry_with_the_same_kit_keeps_it_marked_as_written() {
    let prepared = prepared();
    let service_inner = inner(&prepared.service);
    crate::sync::join_kit::remember(
        service_inner,
        "FICTIONAL-KIT-ONE",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("remembered");
    crate::sync::join_kit::mark_written(service_inner).expect("marked");

    crate::sync::join_kit::remember(
        service_inner,
        "FICTIONAL-KIT-ONE",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("retry");

    assert!(crate::sync::join_kit::is_written(service_inner));
    crate::sync::join_kit::remember(
        service_inner,
        "FICTIONAL-KIT-TWO",
        1,
        &[&*crate::sync::sealing::session_key(&prepared.session).expect("key")],
    )
    .expect("other kit");
    assert!(!crate::sync::join_kit::is_written(service_inner));
}

#[test]
fn the_kit_marker_is_refused_once_removal_began() {
    let prepared = prepared();
    let service_inner = inner(&prepared.service);
    service_inner.retirement.retire();

    let marked = files::mark_kit_written(service_inner, "fictional-package-digest");

    assert!(
        matches!(marked, Err(SyncFailure::StorageFailed)),
        "{marked:?}"
    );
    assert!(!files::kit_written(
        &service_inner.dir,
        "fictional-package-digest"
    ));
}

struct PendingCheckGate {
    inner: Arc<FakeProtector>,
    pending_unprotects: std::sync::atomic::AtomicUsize,
    entered: Mutex<std::sync::mpsc::Sender<()>>,
    release: Mutex<std::sync::mpsc::Receiver<()>>,
}

impl SyncDeviceProtector for PendingCheckGate {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        self.inner.protect(plaintext)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        if std::thread::current().name() == Some("pending-check") {
            let call = self
                .pending_unprotects
                .fetch_add(1, std::sync::atomic::Ordering::SeqCst)
                + 1;
            if call == 3 {
                self.entered
                    .lock()
                    .expect("entered")
                    .send(())
                    .expect("signal");
                self.release
                    .lock()
                    .expect("release")
                    .recv_timeout(std::time::Duration::from_secs(60))
                    .expect("released");
            }
        }
        self.inner.unprotect(blob)
    }

    fn ensure_available(&self) -> Result<(), crate::sync::SyncProtectionError> {
        self.inner.ensure_available()
    }

    fn create_key(&self) -> Result<(), crate::sync::SyncProtectionError> {
        self.inner.create_key()
    }

    fn delete_key(&self) -> Result<bool, crate::sync::SyncProtectionError> {
        self.inner.delete_key()
    }
}

#[test]
fn a_pending_kit_check_racing_a_key_change_never_clears_the_marker_of_the_kit_it_writes() {
    use std::sync::mpsc::channel;
    use std::time::Duration;

    let world = KeyWorld::new();
    let keys = world.lock().expect("world").keys.clone();
    let (activation_reached, activation_seen) = channel::<()>();
    let (activation_go, activation_wait) = channel::<()>();
    let activation_reached = Mutex::new(activation_reached);
    let activation_wait = Mutex::new(activation_wait);
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| {
            let endpoint = request.endpoint().split('?').next().unwrap_or_default();
            if request.method == "POST" && endpoint == "/v1/sync/activate" {
                activation_reached
                    .lock()
                    .expect("reached")
                    .send(())
                    .expect("signal");
                activation_wait
                    .lock()
                    .expect("wait")
                    .recv_timeout(Duration::from_secs(60))
                    .expect("activation released");
            }
            world.lock().expect("world").handle(request)
        }
    });
    let (pending_entered, pending_inside) = channel::<()>();
    let (pending_go, pending_wait) = channel::<()>();
    let protector = Arc::new(PendingCheckGate {
        inner: FakeProtector::new(),
        pending_unprotects: std::sync::atomic::AtomicUsize::new(0),
        entered: Mutex::new(pending_entered),
        release: Mutex::new(pending_wait),
    });
    let service = SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        super::fake::OFFICIAL_URL.to_string(),
        keys.public_key(),
        server,
        protector,
        RecordingPause::new(),
    )
    .expect("service");
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );

    let take = {
        let service = Arc::clone(&service);
        let session = Arc::clone(&session);
        std::thread::Builder::new()
            .name("take-key".to_string())
            .spawn(move || service.sync_take_new_key(session, PASSWORD.as_bytes().to_vec()))
            .expect("take thread")
    };
    activation_seen
        .recv_timeout(Duration::from_secs(60))
        .expect("take_new_key reached the activation");
    assert!(
        journal_pending(&service),
        "setup: the journal is saved before the activation"
    );

    let pending = {
        let service = Arc::clone(&service);
        let session = Arc::clone(&session);
        std::thread::Builder::new()
            .name("pending-check".to_string())
            .spawn(move || service.sync_pending_recovery_kit(session))
            .expect("pending thread")
    };
    pending_inside
        .recv_timeout(Duration::from_secs(60))
        .expect("the pending check read the vault and is about to clear the marks");

    activation_go.send(()).expect("release activation");
    std::thread::sleep(Duration::from_millis(500));
    pending_go.send(()).expect("release pending");
    let seen = pending
        .join()
        .expect("pending thread")
        .expect("pending check");
    assert!(seen.is_none());
    let taken = take.join().expect("take thread").expect("took the key");
    kit_opens(&directory, &taken.recovery_kit);

    let reset = service.unlink();

    assert!(
        matches!(reset, Err(SyncFailure::KeyChangeUnfinished)),
        "Reset Sync was allowed while the vault holds a kit nobody saw: {reset:?}"
    );
    assert!(journal_pending(&service));
}

#[test]
fn a_poisoned_kit_lock_still_lets_the_unlocked_vault_clear_a_stale_marker() {
    let run = interrupted(Activation::Busy);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec()
        )
        .is_err());
    let service_inner = inner(&run.prepared.service);
    let adapter = ProtectionAdapter::new(Arc::clone(&service_inner.protector));
    let journal = sesame_sync::rekey_journal::Journal::load_sealed_with(
        &files::journal_path(&service_inner.dir),
        &adapter,
        &crate::sync::sealing::session_key(&run.prepared.session).expect("key"),
    )
    .expect("journal");
    files::mark_kit_written(
        service_inner,
        journal.package_digest.as_deref().expect("digest"),
    )
    .expect("marker");
    let service = Arc::clone(&run.prepared.service);
    let _ = std::thread::spawn(move || {
        let _held = inner(&service).kit_marks.lock().expect("lock");
        panic!("fictional panic while the kit lock is held");
    })
    .join();
    assert!(inner(&run.prepared.service).kit_marks.is_poisoned());

    assert!(waiting_kit(&run.prepared.service, &run.prepared.session).is_none());
    let reset = run.prepared.service.unlink();
    assert!(reset.is_ok(), "{reset:?}");
}

const PLANTED_KEY: [u8; 32] = [4u8; 32];

fn keys_open_with(service: &Arc<SyncService>, key: &[u8; 32]) -> bool {
    DeviceIdentity::load_sealed(
        &files::identity_path(&inner(service).dir),
        &ProtectionAdapter::new(Arc::clone(&inner(service).protector)),
        key,
    )
    .is_ok()
}

#[test]
fn a_journal_the_device_protector_alone_wrote_is_never_adopted() {
    let prepared = prepared();
    let (package, entries) = {
        let world = prepared.world.lock().expect("world");
        (world.package.clone(), world.entries.clone())
    };
    let list = DeviceList::verify(&entries).expect("list");
    let kit = sesame_core::generate_recovery_kit().expect("kit");
    let recovery = crate::sync::join::recovery_for(&PLANTED_KEY, &kit).expect("recovery");
    let planted = sesame_sync::rekey_journal::Journal::for_adoption(
        &package,
        &list,
        &PLANTED_KEY,
        recovery,
        kit,
        None,
        1,
    )
    .expect("planted journal");
    planted
        .save_with(
            &files::journal_path(&inner(&prepared.service).dir),
            &ProtectionAdapter::new(Arc::clone(&inner(&prepared.service).protector)),
        )
        .expect("older journal written");

    let taken = prepared
        .service
        .sync_take_new_key(Arc::clone(&prepared.session), PASSWORD.as_bytes().to_vec())
        .expect("took the key from the package");

    assert_eq!(taken.vault_epoch, 2);
    assert_ne!(session_key(&prepared.session), PLANTED_KEY);
    assert_eq!(session_key(&prepared.session), NEW_KEY);
}

#[test]
fn taking_a_new_key_seals_the_journal_and_the_device_keys_under_the_right_keys() {
    let run = interrupted(Activation::Busy);
    let old_key = session_key(&run.prepared.session);
    assert!(run
        .prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec()
        )
        .is_err());
    let dir = inner(&run.prepared.service).dir.clone();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(&run.prepared.service).protector));
    let path = files::journal_path(&dir);
    let body: serde_json::Value =
        serde_json::from_slice(&std::fs::read(&path).expect("journal")).expect("json");
    assert_eq!(body["version"], 2);
    assert!(sesame_sync::rekey_journal::Journal::load_with(&path, &adapter).is_err());
    assert!(
        sesame_sync::rekey_journal::Journal::load_sealed_with(&path, &adapter, &old_key).is_ok()
    );
    assert!(
        sesame_sync::rekey_journal::Journal::load_sealed_with(&path, &adapter, &NEW_KEY).is_ok()
    );
    assert!(
        sesame_sync::rekey_journal::Journal::load_sealed_with(&path, &adapter, &PLANTED_KEY)
            .is_err()
    );

    *run.activation.lock().expect("activation") = Activation::Accept;
    run.prepared
        .service
        .sync_take_new_key(
            Arc::clone(&run.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
        .expect("took key");

    assert!(keys_open_with(&run.prepared.service, &NEW_KEY));
    assert!(!keys_open_with(&run.prepared.service, &old_key));
}

#[test]
fn a_key_change_whose_vault_write_fails_leaves_the_device_keys_on_the_old_key() {
    let run = interrupted(Activation::Accept);
    let old_key = session_key(&run.prepared.session);
    let blocker = run.prepared.directory.path("vault.sesame.prev");
    std::fs::create_dir_all(blocker.join("held")).expect("blocking folder");

    let result = run.prepared.service.sync_take_new_key(
        Arc::clone(&run.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    std::fs::remove_dir_all(&blocker).expect("unblocked");
    assert_eq!(result, Err(SyncFailure::StorageFailed));
    assert_eq!(session_key(&run.prepared.session), old_key);
    assert!(keys_open_with(&run.prepared.service, &old_key));
    run.prepared.session.lock();
    let reopened = reopen(&run.prepared.directory, &run.prepared.service);
    assert_eq!(session_key(&reopened), old_key);
    assert!(keys_open_with(&run.prepared.service, &old_key));
    assert!(!keys_open_with(&run.prepared.service, &NEW_KEY));
}

#[path = "epoch_tests.rs"]
mod epoch_tests;

#[path = "departed_tests.rs"]
mod departed_tests;
