use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use serde::Deserialize;
use serde_json::json;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::VaultPayload;
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{build_header, create_entry, plan_header, seal_label};
use sesame_sync::header::Header;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::state::{payload_digest, SyncState};

use super::fake::{FakeKeys, FakeProtector, FakeReply, FakeServer, RecordingPause, PASSWORD};
use super::link_tests::{inner, service};
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::protector::ProtectionAdapter;
use crate::sync::SyncOutcome;

const ACCEPTED_AT: &str = "2026-01-01T00:00:00Z";
const ACCEPTED_UNIX: u64 = 1_767_225_600;

#[derive(Deserialize)]
struct UploadBody {
    header: Header,
    ciphertext: String,
}

#[derive(Deserialize)]
struct RemoveBody {
    entry: DeviceListEntry,
    packages: Vec<sesame_sync::request::KeyPackageV3>,
}

struct RoutineWorld {
    keys: FakeKeys,
    vault_id: String,
    vault_key: [u8; 32],
    identity: DeviceIdentity,
    list: DeviceList,
    entries: Vec<DeviceListEntry>,
    headers: Vec<Header>,
    ciphertexts: HashMap<u64, String>,
    current: u64,
    device_state: String,
    activated: bool,
}

impl RoutineWorld {
    fn new() -> Arc<Mutex<Self>> {
        let keys = FakeKeys::new(11, "official-key");
        let identity = DeviceIdentity::generate().expect("identity");
        let vault_key = fixture_key();
        let vault_id = fixture_payload().vault_id.clone().expect("vault id");
        let create = create_entry(
            &identity,
            &vault_id,
            &seal_label(&vault_key, &vault_id, &identity.device_id, "Android phone")
                .expect("label"),
        );
        let list = DeviceList::verify(std::slice::from_ref(&create)).expect("list");
        Arc::new(Mutex::new(Self {
            keys,
            vault_id,
            vault_key,
            identity,
            list,
            entries: vec![create],
            headers: Vec::new(),
            ciphertexts: HashMap::new(),
            current: 0,
            device_state: "approved".to_string(),
            activated: true,
        }))
    }

    fn add_payload(&mut self, payload: &VaultPayload) {
        let previous = self.headers.last().cloned();
        let plan =
            plan_header(&self.identity.device_id, &self.list, previous.as_ref()).expect("plan");
        let serialized = serialize_payload(payload).expect("serialize");
        let blob = encrypt_bytes(&self.vault_key, &serialized, &plan.aad()).expect("encrypt");
        let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("nonce");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&blob.ciphertext)
            .expect("ciphertext");
        let header = build_header(&self.identity, &plan, &nonce, &ciphertext);
        self.current = header.revision;
        self.ciphertexts
            .insert(header.revision, blob.ciphertext.clone());
        self.headers.push(header);
    }

    fn served(&self, header: &Header) -> serde_json::Value {
        let mut value = serde_json::to_value(header).expect("header");
        value["digest"] = json!(header.digest());
        value["receipt"] = json!(self.keys.receipt(header, ACCEPTED_UNIX));
        value["acceptedAt"] = json!(ACCEPTED_AT);
        value
    }

    fn state(&self) -> FakeReply {
        FakeReply::json(
            200,
            json!({
                "vaultId": self.vault_id,
                "vaultEpoch": 1,
                "currentRevision": self.current,
                "deviceState": self.device_state,
                "activatedEpoch": if self.activated { 1 } else { 0 },
                "deviceId": self.identity.device_id,
            }),
        )
    }

    fn snapshot(&self) -> FakeReply {
        let header = self.headers.last().expect("header");
        FakeReply::json(
            200,
            json!({
                "header": header,
                "acceptedAt": ACCEPTED_AT,
                "ciphertext": self.ciphertexts.get(&header.revision),
            }),
        )
    }

    fn upload(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: UploadBody = serde_json::from_slice(&request.body).expect("upload body");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&body.ciphertext)
            .expect("ciphertext");
        if body.header.verify_ciphertext(&ciphertext).is_err() {
            return FakeReply::json(400, json!({"error":{"code":"sync_invalid"}}));
        }
        if body.header.previous_digest
            != self.headers.last().map(Header::digest).unwrap_or_default()
        {
            return FakeReply::json(409, json!({"error":{"code":"sync_conflict"}}));
        }
        self.current = body.header.revision;
        self.ciphertexts
            .insert(body.header.revision, body.ciphertext.clone());
        self.headers.push(body.header.clone());
        FakeReply::json(
            201,
            json!({
                "revision": body.header.revision,
                "digest": body.header.digest(),
                "receipt": self.keys.receipt(&body.header, ACCEPTED_UNIX),
                "acceptedAt": ACCEPTED_AT,
            }),
        )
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
                let headers: Vec<serde_json::Value> = self
                    .headers
                    .iter()
                    .filter(|header| header.revision > after)
                    .map(|header| self.served(header))
                    .collect();
                FakeReply::json(200, json!({"headers": headers}))
            }
            ("GET", "/v1/sync/snapshot") => self.snapshot(),
            ("POST", "/v1/sync/snapshots") => self.upload(request),
            ("POST", "/v1/sync/devices/remove") => {
                let body: RemoveBody = serde_json::from_slice(&request.body).expect("remove");
                assert_eq!(body.entry.kind, sesame_sync::devicelist::ENTRY_REMOVE);
                assert_eq!(body.entry.subject_device_id, self.identity.device_id);
                assert!(body.packages.is_empty());
                self.device_state = "none".to_string();
                FakeReply::empty(204)
            }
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

fn fixture_payload() -> VaultPayload {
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
            Ok(payload_digest(&bytes))
        })
        .expect("digest")
}

fn local_session() -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked");
    (session, directory)
}

fn install_state(service: &Arc<crate::sync::SyncService>, world: &RoutineWorld, digest: String) {
    let mut state = SyncState::new(&world.vault_id, &world.identity.device_id);
    state.entries = world.entries.clone();
    state.activated_epoch = 1;
    state.payload_digest = digest;
    state.head = world.headers.first().cloned();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(service).protector));
    world
        .identity
        .save_with(&files::identity_path(&inner(service).dir), &adapter)
        .expect("identity");
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(service).dir),
        &state,
        &adapter,
    )
    .expect("state");
}

fn routine(
    world: &Arc<Mutex<RoutineWorld>>,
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

#[test]
fn a_clean_phone_pulls_a_newer_snapshot_and_writes_a_checkpoint() {
    let world = RoutineWorld::new();
    let mut payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    payload.vault_name = "Fictional pulled vault".to_string();
    payload.revision += 1;
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(status.revision, 2);
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional pulled vault"
    );
    assert!(server
        .requests()
        .iter()
        .any(|request| request.endpoint() == "/v1/sync/checkpoints" && request.method == "POST"));
    let state = sesame_sync::state::read_protected_with(
        &files::state_path(&inner(&service).dir),
        &ProtectionAdapter::new(Arc::clone(&inner(&service).protector)),
    )
    .expect("state");
    assert_eq!(state.head_revision(), 2);
    assert!(state.receipt.is_some());
}

#[test]
fn a_changed_phone_pushes_a_signed_header_and_verifies_the_receipt() {
    let world = RoutineWorld::new();
    let payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional local edit".to_string();
            core.commit(changed)
        })
        .expect("edit");
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(world.lock().expect("world").current, 2);
    let upload = server
        .requests()
        .into_iter()
        .find(|request| request.endpoint() == "/v1/sync/snapshots")
        .expect("upload");
    let body: UploadBody = serde_json::from_slice(&upload.body).expect("body");
    assert_eq!(body.header.revision, 2);
    assert!(!body.header.signature.is_empty());
}

#[test]
fn two_changed_sides_write_recovery_copies_and_keep_the_phone_vault() {
    let world = RoutineWorld::new();
    let mut remote = fixture_payload();
    world.lock().expect("world").add_payload(&remote);
    remote.vault_name = "Fictional other device edit".to_string();
    remote.revision += 1;
    world.lock().expect("world").add_payload(&remote);
    let (service, _server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional local edit".to_string();
            core.commit(changed)
        })
        .expect("edit");
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::ConflictResolvedWithBackup);
    assert_eq!(session.vault_name().expect("name"), "Fictional local edit");
    assert_eq!(world.lock().expect("world").current, 3);
    let backups = std::fs::read_dir(sesame_sync::conflict_backup::backup_dir(
        &inner(&service).dir,
    ))
    .expect("backups")
    .count();
    assert_eq!(backups, 2);
}

#[test]
fn a_removed_device_stops_without_touching_the_local_vault() {
    let world = RoutineWorld::new();
    let payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    world.lock().expect("world").device_state = "pairing".to_string();
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    let before = session.vault_name().expect("name");
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::LeftOrRemoved);
    assert_eq!(session.vault_name().expect("name"), before);
    assert!(!server
        .requests()
        .iter()
        .any(|request| request.endpoint() == "/v1/sync/snapshots"));
}

#[test]
fn the_token_is_never_sent_before_the_capability_check_passes() {
    let world = RoutineWorld::new();
    let payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    service.sync_now(Arc::clone(&session)).expect("sync");
    let requests = server.requests();
    let sync_requests: Vec<_> = requests
        .iter()
        .filter(|request| request.endpoint().starts_with("/v1/sync/"))
        .collect();
    assert!(!sync_requests.is_empty());
    assert!(sync_requests.iter().all(|request| request.authorized()));
    let capabilities = requests
        .iter()
        .position(|request| request.endpoint() == "/v1/capabilities")
        .expect("capability check");
    let first_sync = requests
        .iter()
        .position(|request| request.endpoint().starts_with("/v1/sync/"))
        .expect("sync request");
    assert!(capabilities < first_sync);
    assert!(!requests[capabilities].authorized());
}

#[test]
fn leaving_removes_the_sync_identity_and_state_but_keeps_the_account_link() {
    let world = RoutineWorld::new();
    let payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    let (service, server, protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    let before = session.vault_name().expect("name");
    let left = service
        .leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("left");
    assert!(left);
    assert_eq!(session.vault_name().expect("name"), before);
    assert!(!protector.deleted.load(std::sync::atomic::Ordering::SeqCst));
    assert!(!files::state_path(&inner(&service).dir).exists());
    assert!(!files::identity_path(&inner(&service).dir).exists());
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_some());
    assert!(server
        .requests()
        .iter()
        .any(|request| request.endpoint() == "/v1/sync/devices/remove"));
}

#[test]
fn unlinking_deletes_the_account_connection_and_the_protector_key() {
    let world = RoutineWorld::new();
    let payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    let (service, _server, protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    let revoked = service.unlink().expect("unlinked");
    assert!(revoked);
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_none());
    assert!(!files::state_path(&inner(&service).dir).exists());
    assert!(!files::identity_path(&inner(&service).dir).exists());
    assert!(protector.deleted.load(std::sync::atomic::Ordering::SeqCst));
}
