use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use serde::Deserialize;
use serde_json::json;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::{Passkey, VaultPayload};
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{build_header, create_entry, plan_header, seal_label};
use sesame_sync::header::Header;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::state::{payload_digest, SyncState};

use super::fake::{
    FakeKeys, FakeProtector, FakeReply, FakeServer, RecordingPause, OFFICIAL_URL, PASSWORD,
};
use super::link_tests::inner;
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::protector::ProtectionAdapter;
use crate::sync::{
    RemovalOutcome, SyncConflictChoice, SyncFailure, SyncLeaveResult, SyncOutcome, VaultRemoval,
};
use crate::test_support::{fixture_key, fixture_payload};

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

pub(super) struct RoutineWorld {
    pub(super) keys: FakeKeys,
    pub(super) vault_id: String,
    pub(super) vault_key: [u8; 32],
    pub(super) identity: DeviceIdentity,
    list: DeviceList,
    pub(super) entries: Vec<DeviceListEntry>,
    pub(super) headers: Vec<Header>,
    pub(super) ciphertexts: HashMap<u64, String>,
    pub(super) current: u64,
    pub(super) device_state: String,
    pub(super) activated: bool,
    pub(super) minimum_android: Option<String>,
    pub(super) overrides: Vec<(&'static str, &'static str, FakeReply)>,
}

impl RoutineWorld {
    pub(super) fn new() -> Arc<Mutex<Self>> {
        Self::for_vault(
            fixture_key(),
            fixture_payload().vault_id.clone().expect("vault id"),
        )
    }

    pub(super) fn for_vault(vault_key: [u8; 32], vault_id: String) -> Arc<Mutex<Self>> {
        let keys = FakeKeys::new(11, "official-key");
        let identity = DeviceIdentity::generate().expect("identity");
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
            minimum_android: None,
            overrides: Vec::new(),
        }))
    }

    pub(super) fn add_payload(&mut self, payload: &VaultPayload) {
        self.add_bytes(&serialize_payload(payload).expect("serialize"));
    }

    pub(super) fn add_bytes(&mut self, serialized: &[u8]) {
        let previous = self.headers.last().cloned();
        let plan =
            plan_header(&self.identity.device_id, &self.list, previous.as_ref()).expect("plan");
        let blob = encrypt_bytes(&self.vault_key, serialized, &plan.aad()).expect("encrypt");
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
        if let Some((_, _, reply)) = self
            .overrides
            .iter()
            .find(|(method, path, _)| *method == request.method && *path == endpoint)
        {
            return reply.clone();
        }
        match (request.method.as_str(), endpoint) {
            ("GET", "/v1/capabilities") => {
                FakeReply::bytes(200, self.keys.capabilities(self.minimum_android.as_deref()))
            }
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
            ("DELETE", "/v1/desktop/connection") => FakeReply::empty(204),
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

pub(super) fn local_digest(session: &Arc<VaultSession>) -> String {
    session
        .with_core(|core| {
            let payload = core.open_payload()?;
            let bytes =
                serde_json::to_vec(&*payload).map_err(|_| crate::error::MobileError::Internal)?;
            Ok(payload_digest(&bytes))
        })
        .expect("digest")
}

pub(super) fn local_change_digest(session: &Arc<VaultSession>) -> String {
    session
        .with_core(|core| {
            let payload = core.open_payload()?;
            sesame_sync::state::change_digest(&payload)
                .map_err(|_| crate::error::MobileError::Internal)
        })
        .expect("digest")
}

pub(super) fn local_session() -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked");
    (session, directory)
}

pub(super) fn install_state(
    service: &Arc<crate::sync::SyncService>,
    world: &RoutineWorld,
    digest: String,
) {
    let mut state = SyncState::new(&world.vault_id, &world.identity.device_id);
    state.entries = world.entries.clone();
    state.activated_epoch = 1;
    state.payload_digest = digest;
    state.head = world.headers.first().cloned();
    let adapter = ProtectionAdapter::new(Arc::clone(&inner(service).protector));
    world
        .identity
        .save_sealed(
            &files::identity_path(&inner(service).dir),
            &adapter,
            &world.vault_key,
        )
        .expect("identity");
    sesame_sync::identity::pin_list(
        &files::identity_path(&inner(service).dir),
        &adapter,
        &world.vault_key,
        &DeviceList::verify(&world.entries).expect("list"),
    )
    .expect("pinned");
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(service).dir),
        &state,
        &adapter,
    )
    .expect("state");
    crate::sync::key_check::record(inner(service), &world.vault_id, 1, &world.vault_key)
        .expect("key check");
}

pub(super) fn routine(
    world: &Arc<Mutex<RoutineWorld>>,
) -> (
    Arc<crate::sync::SyncService>,
    Arc<FakeServer>,
    Arc<FakeProtector>,
) {
    routine_for_version(world, "0.1.0")
}

pub(super) fn routine_for_version(
    world: &Arc<Mutex<RoutineWorld>>,
    app_version: &str,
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
    let transport: Arc<dyn crate::sync::SyncTransport> = server.clone();
    let protection: Arc<dyn crate::sync::SyncDeviceProtector> = protector.clone();
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        app_version.to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protection,
        RecordingPause::new(),
    )
    .expect("service");
    (service, server, protector)
}

struct ConflictRun {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<crate::sync::SyncService>,
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    session: Arc<VaultSession>,
    directory: crate::test_support::TestDir,
}

fn conflicted() -> ConflictRun {
    let world = RoutineWorld::new();
    let mut remote = fixture_payload();
    world.lock().expect("world").add_payload(&remote);
    remote.vault_name = "Fictional other device edit".to_string();
    remote.revision += 1;
    world.lock().expect("world").add_payload(&remote);
    let (service, server, protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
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
    assert_eq!(status.outcome, SyncOutcome::Conflict);
    ConflictRun {
        world,
        service,
        server,
        protector,
        session,
        directory,
    }
}

fn backup_count(service: &Arc<crate::sync::SyncService>) -> usize {
    std::fs::read_dir(sesame_sync::conflict_backup::backup_dir(
        &inner(service).dir,
    ))
    .map(|entries| entries.count())
    .unwrap_or(0)
}

pub(super) fn state_of(service: &Arc<crate::sync::SyncService>) -> SyncState {
    sesame_sync::state::read_protected_with(
        &files::state_path(&inner(service).dir),
        &ProtectionAdapter::new(Arc::clone(&inner(service).protector)),
    )
    .expect("state")
}

pub(super) fn snapshot_posts(server: &Arc<FakeServer>) -> usize {
    server
        .requests()
        .iter()
        .filter(|request| request.method == "POST" && request.endpoint() == "/v1/sync/snapshots")
        .count()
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

struct PullRun {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<crate::sync::SyncService>,
    session: Arc<VaultSession>,
    _directory: crate::test_support::TestDir,
}

fn about_to_pull(remote_name: &str) -> PullRun {
    let world = RoutineWorld::new();
    let mut payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    payload.vault_name = remote_name.to_string();
    payload.revision += 1;
    world.lock().expect("world").add_payload(&payload);
    let (service, _server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    PullRun {
        world,
        service,
        session,
        _directory: directory,
    }
}

fn every_passkey(payload: &VaultPayload) -> serde_json::Value {
    json!(payload
        .entries
        .iter()
        .map(|entry| (&entry.id, &entry.passkeys))
        .collect::<Vec<_>>())
}

#[test]
fn passkeys_from_another_device_stay_whole_through_a_download_a_reopen_and_an_upload() {
    let world = RoutineWorld::new();
    let mut payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    payload.entries[0].passkeys = ["river", "harbour"]
        .map(|name| Passkey {
            credential_id: format!("fictional-credential-{name}"),
            rp_id: format!("{name}.example.test"),
            user_handle: format!("fictional-handle-{name}"),
            username: format!("{name}@example.test"),
            user_display_name: format!("Fictional {name}"),
            private_key: format!("fictional-private-key-{name}"),
            created_at: 1_780_000_000 + name.len() as u64,
        })
        .to_vec();
    payload.revision += 1;
    world.lock().expect("world").add_payload(&payload);
    let made_on_the_desktop = every_passkey(&payload);
    let (service, _server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );

    let status = service.sync_now(Arc::clone(&session)).expect("download");
    assert_eq!(status.outcome, SyncOutcome::Pulled);
    session.lock();

    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let session = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("reopened");
    let on_the_phone = session
        .with_core(|core| {
            let opened = core.open_payload()?;
            Ok(every_passkey(&opened))
        })
        .expect("payload");
    assert_eq!(on_the_phone, made_on_the_desktop);

    session
        .with_core(|core| core.create_folder("Made on the phone").map(|_| ()))
        .expect("edit");
    let status = service.sync_now(Arc::clone(&session)).expect("upload");
    assert_eq!(status.outcome, SyncOutcome::Pushed);

    let world = world.lock().expect("world");
    let header = world.headers.last().expect("head");
    let blob = sesame_core::types::CipherBlob {
        nonce: header.nonce.clone(),
        ciphertext: world.ciphertexts[&header.revision].clone(),
    };
    let uploaded =
        VaultLoader::open_snapshot(header.version, &world.vault_key, &blob, &header.aad())
            .expect("uploaded vault");
    assert_eq!(every_passkey(uploaded.payload()), made_on_the_desktop);
}

#[test]
fn an_automatic_download_first_keeps_a_copy_of_the_vault_it_replaces() {
    let run = about_to_pull("Fictional pulled vault");

    let status = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    let copies = run
        .service
        .sync_list_conflict_backups(Arc::clone(&run.session))
        .expect("copies");
    assert_eq!(copies.len(), 1);
    assert_eq!(copies[0].side, "this-device");
    assert_eq!(copies[0].revision, 1);
    assert!(copies[0].readable);
    run.service
        .sync_restore_conflict_backup(Arc::clone(&run.session), copies[0].name.clone())
        .expect("the copy restores");
    assert_eq!(
        run.session.vault_name().expect("name"),
        crate::fixtures::FIXTURE_VAULT_NAME
    );
}

#[test]
fn a_download_that_cannot_keep_a_copy_changes_neither_the_vault_nor_the_state() {
    let run = about_to_pull("Fictional pulled vault");
    let blocked = sesame_sync::conflict_backup::backup_dir(&inner(&run.service).dir);
    std::fs::write(&blocked, b"not a folder").expect("a file where the copies go");
    let digest_before = local_digest(&run.session);

    let result = run.service.sync_now(Arc::clone(&run.session));

    assert_eq!(result.err(), Some(SyncFailure::StorageFailed));
    assert_eq!(local_digest(&run.session), digest_before);
    assert_eq!(
        run.session.vault_name().expect("name"),
        crate::fixtures::FIXTURE_VAULT_NAME
    );
    assert_eq!(state_of(&run.service).head_revision(), 1);
}

#[test]
fn a_run_that_replaces_nothing_keeps_no_copy() {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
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

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(backup_count(&service), 0);
}

#[test]
fn copies_from_many_downloads_stay_within_the_limit_and_the_newest_is_kept() {
    let run = about_to_pull("Fictional pulled vault 2");
    let downloads = sesame_sync::conflict_backup::MAX_BACKUPS as u64 + 2;
    for revision in 2..2 + downloads {
        if revision > 2 {
            let mut next = fixture_payload();
            next.vault_name = format!("Fictional pulled vault {revision}");
            next.revision += revision - 1;
            run.world.lock().expect("world").add_payload(&next);
        }
        let status = run
            .service
            .sync_now(Arc::clone(&run.session))
            .expect("sync");
        assert_eq!(status.outcome, SyncOutcome::Pulled);
        assert_eq!(status.revision, revision);
    }

    let copies = run
        .service
        .sync_list_conflict_backups(Arc::clone(&run.session))
        .expect("copies");
    assert_eq!(copies.len(), sesame_sync::conflict_backup::MAX_BACKUPS);
    assert!(copies.iter().any(|copy| copy.revision == downloads));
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
fn a_found_conflict_changes_nothing_and_uploads_nothing() {
    let run = conflicted();
    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional local edit"
    );
    assert_eq!(run.world.lock().expect("world").current, 2);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(backup_count(&run.service), 0);
    assert_eq!(state_of(&run.service).head_revision(), 1);
}

#[test]
fn a_conflict_stays_a_conflict_across_a_new_service() {
    let run = conflicted();
    let keys = run.world.lock().expect("world").keys.clone();
    let dir = inner(&run.service).dir.to_string_lossy().into_owned();
    let transport: Arc<dyn crate::sync::SyncTransport> = run.server.clone();
    let protector: Arc<dyn crate::sync::SyncDeviceProtector> = run.protector.clone();
    let second = crate::sync::SyncService::build(
        dir,
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protector,
        RecordingPause::new(),
    )
    .expect("service");
    let status = second.sync_now(Arc::clone(&run.session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Conflict);
    assert_eq!(run.world.lock().expect("world").current, 2);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional local edit"
    );
    assert_eq!(backup_count(&second), 0);
    assert_eq!(state_of(&second).head_revision(), 1);
}

#[test]
fn conflict_details_show_both_sides() {
    let run = conflicted();
    let details = run
        .service
        .sync_conflict_details(Arc::clone(&run.session))
        .expect("details");
    assert_eq!(details.this_device.device_label, "This device");
    assert_eq!(details.this_device.revision, 1);
    assert_eq!(details.this_device.entry_count, 3);
    assert_eq!(details.other_device.device_label, "Android phone");
    assert_eq!(details.other_device.revision, 2);
    assert_eq!(details.other_device.entry_count, 3);
    assert_eq!(details.other_device.changed_at, ACCEPTED_AT);
}

#[test]
fn resolving_by_keeping_this_device_uploads_over_the_other_head() {
    let run = conflicted();
    let resolution = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::ThisDevice)
        .expect("resolved");
    assert_eq!(resolution.revision, 3);
    assert_eq!(resolution.vault_epoch, 1);
    assert_eq!(resolution.entry_count, 3);
    assert_eq!(resolution.recovery_copies.len(), 2);
    assert_eq!(run.world.lock().expect("world").current, 3);
    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional local edit"
    );
    assert_eq!(state_of(&run.service).head_revision(), 3);
    assert_eq!(snapshot_posts(&run.server), 1);
}

#[test]
fn resolving_by_keeping_the_other_device_replaces_the_local_vault() {
    let run = conflicted();
    let resolution = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::OtherDevice)
        .expect("resolved");
    assert_eq!(resolution.revision, 2);
    assert_eq!(resolution.vault_epoch, 1);
    assert_eq!(resolution.entry_count, 3);
    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional other device edit"
    );
    let state = state_of(&run.service);
    assert_eq!(state.head_revision(), 2);
    assert_eq!(state.payload_digest, local_change_digest(&run.session));
    assert_eq!(snapshot_posts(&run.server), 0);
}

#[test]
fn restoring_a_conflict_backup_brings_back_the_other_vault() {
    let run = conflicted();
    run.service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::ThisDevice)
        .expect("resolved");
    let backups = run
        .service
        .sync_list_conflict_backups(Arc::clone(&run.session))
        .expect("backups");
    assert_eq!(backups.len(), 2);
    let other = backups
        .iter()
        .find(|backup| backup.side == "other-device")
        .expect("other copy");
    assert_eq!(other.revision, 2);
    let restored = run
        .service
        .sync_restore_conflict_backup(Arc::clone(&run.session), other.name.clone())
        .expect("restored");
    assert_eq!(restored.revision, 2);
    assert_eq!(restored.entry_count, 3);
    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional other device edit"
    );
    assert_eq!(backup_count(&run.service), 3);
    assert!(state_of(&run.service).payload_digest.is_empty());
}

#[test]
fn each_conflict_keeps_and_lists_one_copy_of_each_side() {
    let run = conflicted();
    let again = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");
    assert_eq!(again.outcome, SyncOutcome::Conflict);
    assert_eq!(backup_count(&run.service), 0);
    let resolution = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::OtherDevice)
        .expect("resolved");
    assert_eq!(backup_count(&run.service), 2);
    let listed = run
        .service
        .sync_list_conflict_backups(Arc::clone(&run.session))
        .expect("backups");
    assert_eq!(listed.len(), 2);
    let mut sides: Vec<&str> = listed.iter().map(|backup| backup.side.as_str()).collect();
    sides.sort_unstable();
    assert_eq!(sides, ["other-device", "this-device"]);
    let mut names: Vec<String> = listed.iter().map(|backup| backup.name.clone()).collect();
    names.sort_unstable();
    let mut written = resolution.recovery_copies.clone();
    written.sort_unstable();
    assert_eq!(names, written);
}

#[test]
fn a_resolution_after_lock_is_refused_and_changes_nothing() {
    let run = conflicted();
    run.session.lock();
    let result = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::OtherDevice);
    assert_eq!(result, Err(SyncFailure::Locked));
    assert_eq!(backup_count(&run.service), 0);
    let path = run.directory.path("vault.sesame");
    let reopened = VaultSession::unlock(
        path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    assert_eq!(reopened.vault_name().expect("name"), "Fictional local edit");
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

pub(super) struct Joined {
    pub(super) world: Arc<Mutex<RoutineWorld>>,
    pub(super) service: Arc<crate::sync::SyncService>,
    pub(super) server: Arc<FakeServer>,
    pub(super) session: Arc<VaultSession>,
    pub(super) directory: crate::test_support::TestDir,
}

pub(super) fn joined_world() -> Joined {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    Joined {
        world,
        service,
        server,
        session,
        directory,
    }
}

fn another_vault(name: &str) -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let created = crate::setup::create_vault(
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        name.to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    created
        .session
        .complete_recovery_setup(created.recovery_kit.clone())
        .expect("finished");
    (created.session, directory)
}

fn snapshot_reads(server: &Arc<FakeServer>) -> usize {
    server
        .requests()
        .iter()
        .filter(|request| request.method == "GET" && request.endpoint() == "/v1/sync/snapshot")
        .count()
}

fn head_opens_with_the_synced_key(world: &Arc<Mutex<RoutineWorld>>) -> bool {
    let world = world.lock().expect("world");
    let header = world.headers.last().expect("head").clone();
    let blob = sesame_core::types::CipherBlob {
        nonce: header.nonce.clone(),
        ciphertext: world
            .ciphertexts
            .get(&header.revision)
            .expect("ciphertext")
            .clone(),
    };
    VaultLoader::open_snapshot(header.version, &world.vault_key, &blob, &header.aad()).is_ok()
}

#[test]
fn a_different_local_vault_is_never_uploaded_and_sync_pauses() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    session.lock();
    let (other, other_directory) = another_vault("Fictional replacement vault");
    assert_ne!(
        other.vault_id().expect("id"),
        Some(world.lock().expect("world").vault_id.clone())
    );
    let before = std::fs::read(other_directory.path("vault.sesame")).expect("vault");
    let state_before = state_of(&service);

    let status = service.sync_now(Arc::clone(&other)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherVault);
    assert_eq!(
        status.alarm.as_deref(),
        Some(crate::sync::SYNC_OTHER_VAULT_MESSAGE)
    );
    assert!(!server
        .requests()
        .iter()
        .any(|request| request.endpoint().starts_with("/v1/sync/")));
    assert_eq!(world.lock().expect("world").current, 1);
    assert!(head_opens_with_the_synced_key(&world));
    assert_eq!(
        std::fs::read(other_directory.path("vault.sesame")).expect("vault"),
        before
    );
    assert_eq!(state_of(&service), state_before);
}

#[test]
fn a_different_local_vault_is_never_replaced_by_a_newer_synced_snapshot() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let mut newer = fixture_payload();
    newer.vault_name = "Fictional newer synced vault".to_string();
    newer.revision += 1;
    world.lock().expect("world").add_payload(&newer);
    session.lock();
    let (other, other_directory) = another_vault("Fictional replacement vault");
    let before = std::fs::read(other_directory.path("vault.sesame")).expect("vault");

    let status = service.sync_now(Arc::clone(&other)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherVault);
    assert_eq!(snapshot_reads(&server), 0);
    assert_eq!(snapshot_posts(&server), 0);
    assert_eq!(
        other.vault_name().expect("name"),
        "Fictional replacement vault"
    );
    assert_eq!(
        std::fs::read(other_directory.path("vault.sesame")).expect("vault"),
        before
    );
}

#[test]
fn restoring_the_copy_from_before_joining_pauses_sync_and_uploads_nothing() {
    let Joined {
        world,
        service,
        server,
        session,
        directory,
    } = joined_world();
    let (earlier, earlier_directory) = another_vault("Fictional phone vault from before the join");
    earlier.lock();
    let backups = directory.path("backups");
    std::fs::create_dir_all(&backups).expect("backups");
    let name = "sesame-before-join-1700000000-fictional.sesame".to_string();
    std::fs::copy(earlier_directory.path("vault.sesame"), backups.join(&name)).expect("copy");
    let inspection = session
        .inspect_safety_copy(name, PASSWORD.as_bytes().to_vec())
        .expect("inspected");
    assert_eq!(inspection.case, crate::backups::ReplaceCase::DifferentVault);
    session
        .replace_from_backup(inspection.token, inspection.case)
        .expect("replaced");
    let reopened = VaultSession::unlock_with_sync(
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
        Arc::clone(&service),
    )
    .expect("unlocked");

    let status = service.sync_now(Arc::clone(&reopened)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherVault);
    assert_eq!(snapshot_posts(&server), 0);
    assert!(head_opens_with_the_synced_key(&world));
    assert_eq!(
        reopened.vault_name().expect("name"),
        "Fictional phone vault from before the join"
    );
}

#[test]
fn sync_resumes_when_the_joined_vault_is_back_on_the_phone() {
    let Joined {
        service,
        server,
        session,
        ..
    } = joined_world();
    let (other, _other_directory) = another_vault("Fictional replacement vault");
    assert_eq!(
        service.sync_now(Arc::clone(&other)).expect("sync").outcome,
        SyncOutcome::OtherVault
    );

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&server), 0);
}

#[test]
fn an_upload_of_a_different_vault_is_refused_where_it_is_sealed() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let (other, _other_directory) = another_vault("Fictional replacement vault");
    let inner = inner(&service);
    let client = crate::sync::link::connect(inner).expect("client");
    let key = crate::sync::sealing::session_key(&session).expect("key");
    let identity = crate::sync::protector::load_identity(&inner.dir, &inner.protector, &key)
        .expect("identity")
        .expect("present");
    let mut state = state_of(&service);
    let refreshed = crate::sync::transfer::refresh(&client, &state)
        .ok()
        .expect("refreshed");
    let previous = state.head.clone();

    let result = crate::sync::transfer::upload(
        inner,
        &client,
        &identity,
        &other,
        &mut state,
        &refreshed,
        crate::sync::transfer::UploadBase {
            previous: previous.as_ref(),
            expected_digest: None,
        },
    );

    assert!(matches!(
        result,
        Err(crate::sync::transfer::RunError::OtherVault)
    ));
    assert_eq!(snapshot_posts(&server), 0);
    assert_eq!(state_of(&service).pending_upload, None);
    assert!(head_opens_with_the_synced_key(&world));
}

fn no_sync_requests(server: &Arc<FakeServer>, after: usize) -> bool {
    !server.requests()[after..]
        .iter()
        .any(|request| request.endpoint().starts_with("/v1/sync/"))
}

#[test]
fn a_joined_phone_without_a_key_check_pauses_sync_and_uploads_nothing() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    std::fs::remove_file(crate::sync::key_check::key_check_path(&inner(&service).dir))
        .expect("key check removed");
    rename(&session, "Fictional edit with no key check");
    let before = server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherKey);
    assert!(no_sync_requests(&server, before));
    assert!(head_opens_with_the_synced_key(&world));
}

#[test]
fn a_damaged_key_check_pauses_sync_and_uploads_nothing() {
    let Joined {
        service,
        server,
        session,
        ..
    } = joined_world();
    let path = crate::sync::key_check::key_check_path(&inner(&service).dir);
    let mut stored = std::fs::read(&path).expect("key check");
    let last = stored.len() - 2;
    stored[last] ^= 1;
    std::fs::write(&path, stored).expect("damaged");
    rename(&session, "Fictional edit with a damaged key check");
    let before = server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::OtherKey);
    assert!(no_sync_requests(&server, before));
}

const CHANGED_PASSWORD: &str = "fictional-heron-lantern-77";

struct SyncedPhone {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<crate::sync::SyncService>,
    session: Arc<VaultSession>,
    kit: Vec<u8>,
    directory: crate::test_support::TestDir,
}

fn session_key(session: &Arc<VaultSession>) -> [u8; 32] {
    *crate::sync::sealing::session_key(session).expect("vault key")
}

fn phone_with_its_own_vault(joined: bool) -> SyncedPhone {
    let directory = crate::test_support::TestDir::new();
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = crate::setup::create_vault(
        path.clone(),
        "Fictional synced vault".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    created
        .session
        .complete_recovery_setup(created.recovery_kit.clone())
        .expect("finished");
    let key = session_key(&created.session);
    let world = RoutineWorld::for_vault(key, created.session.vault_id().expect("id").expect("id"));
    let payload = created
        .session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, _server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    if joined {
        install_state(
            &service,
            &world.lock().expect("world"),
            local_digest(&created.session),
        );
    }
    created.session.lock();
    let session =
        VaultSession::unlock_with_sync(path, PASSWORD.as_bytes().to_vec(), Arc::clone(&service))
            .expect("unlocked with Sync");
    SyncedPhone {
        world,
        service,
        session,
        kit: created.recovery_kit,
        directory,
    }
}

fn file_opens_with_password(phone: &SyncedPhone, password: &str) -> bool {
    let bytes = VaultLoader::read_bytes(&phone.directory.path("vault.sesame")).expect("vault");
    VaultLoader::load(&bytes, Credential::MasterPassword(password)).is_ok()
}

fn file_opens_with_kit(phone: &SyncedPhone, kit: &[u8]) -> bool {
    let bytes = VaultLoader::read_bytes(&phone.directory.path("vault.sesame")).expect("vault");
    let kit = std::str::from_utf8(kit).expect("kit text");
    VaultLoader::load(&bytes, Credential::RecoveryKit(kit)).is_ok()
}

#[test]
fn changing_the_master_password_on_a_synced_phone_keeps_the_key_and_sync_running() {
    let phone = phone_with_its_own_vault(true);
    let key_before = session_key(&phone.session);

    let changed = phone
        .session
        .change_master_password(
            Some(PASSWORD.as_bytes().to_vec()),
            Some(phone.kit.clone()),
            CHANGED_PASSWORD.as_bytes().to_vec(),
        )
        .expect("password changed");

    assert_eq!(session_key(&phone.session), key_before);
    assert!(file_opens_with_password(&phone, CHANGED_PASSWORD));
    assert!(!file_opens_with_password(&phone, PASSWORD));
    assert!(file_opens_with_kit(&phone, &changed.recovery_kit));
    assert!(!file_opens_with_kit(&phone, &phone.kit));
    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    rename(&phone.session, "Fictional edit after the password change");
    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(phone.world.lock().expect("world").current, 2);
    assert!(head_opens_with_the_synced_key(&phone.world));
}

#[test]
fn changing_the_master_password_on_a_linked_phone_that_never_joined_makes_a_new_key() {
    let phone = phone_with_its_own_vault(false);
    let key_before = session_key(&phone.session);

    phone
        .session
        .change_master_password(
            Some(PASSWORD.as_bytes().to_vec()),
            Some(phone.kit.clone()),
            CHANGED_PASSWORD.as_bytes().to_vec(),
        )
        .expect("password changed");

    assert_ne!(session_key(&phone.session), key_before);
    assert!(file_opens_with_password(&phone, CHANGED_PASSWORD));
}

#[test]
fn replacing_the_recovery_kit_on_a_synced_phone_keeps_the_key_and_sync_running() {
    let phone = phone_with_its_own_vault(true);
    let key_before = session_key(&phone.session);
    let now = std::time::Instant::now();

    let replaced = phone
        .session
        .with_core(|core| {
            core.request_recovery_replacement(now, &crate::recovery::BootClock::at(100))?;
            core.complete_recovery_replacement(
                now,
                &crate::recovery::BootClock::at(100 + crate::recovery::MINIMUM_WAIT_SECS),
                PASSWORD.as_bytes(),
            )
        })
        .expect("kit replaced");

    assert_eq!(session_key(&phone.session), key_before);
    assert!(file_opens_with_kit(&phone, &replaced.recovery_kit));
    assert!(!file_opens_with_kit(&phone, &phone.kit));
    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
}

#[test]
fn the_key_check_holds_the_vault_id_the_epoch_and_a_digest_but_never_the_key() {
    let Joined { world, service, .. } = joined_world();
    let stored =
        std::fs::read(crate::sync::key_check::key_check_path(&inner(&service).dir)).expect("file");
    let key = world.lock().expect("world").vault_key;
    assert!(!stored.windows(key.len()).any(|window| window == key));
    assert!(!String::from_utf8_lossy(&stored).contains(&URL_SAFE_NO_PAD.encode(key)));
    let body = inner(&service)
        .protector
        .unprotect(stored)
        .expect("opens with the device key");
    let record: serde_json::Value = serde_json::from_slice(&body).expect("record");
    let mut fields: Vec<&str> = record
        .as_object()
        .expect("object")
        .keys()
        .map(String::as_str)
        .collect();
    fields.sort_unstable();
    assert_eq!(fields, vec!["check", "epoch", "vaultId"]);
    assert_eq!(
        record["vaultId"],
        json!(world.lock().expect("world").vault_id)
    );
    assert_eq!(record["epoch"], json!(1));
    assert_eq!(record["check"].as_str().expect("check").len(), 43);
}

#[test]
fn removing_sync_removes_the_key_check() {
    let Joined { service, .. } = joined_world();
    let path = crate::sync::key_check::key_check_path(&inner(&service).dir);
    assert!(path.exists());

    service.unlink().expect("unlinked");

    assert!(!path.exists());
}

#[test]
fn keeping_this_phone_in_a_conflict_never_uploads_a_different_vault() {
    let run = conflicted();
    run.session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_id = Some("fictional-other-vault-id".to_string());
            core.commit(changed)
        })
        .expect("vault replaced under the same key");
    let posts = snapshot_posts(&run.server);

    let result = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::ThisDevice);

    assert!(matches!(result, Err(SyncFailure::OtherVault)));
    assert_eq!(snapshot_posts(&run.server), posts);
    assert_eq!(state_of(&run.service).pending_upload, None);
    assert!(head_opens_with_the_synced_key(&run.world));
}

struct Hold {
    method: &'static str,
    endpoint: &'static str,
    entered: std::sync::mpsc::Sender<()>,
    release: std::sync::mpsc::Receiver<()>,
}

struct Reachable {
    server: Arc<FakeServer>,
    down: std::sync::atomic::AtomicBool,
    hold: Mutex<Option<Hold>>,
}

impl Reachable {
    fn hold_next(
        &self,
        method: &'static str,
        endpoint: &'static str,
    ) -> (std::sync::mpsc::Receiver<()>, std::sync::mpsc::Sender<()>) {
        let (entered, entry) = std::sync::mpsc::channel();
        let (release, held) = std::sync::mpsc::channel();
        *self.hold.lock().expect("hold") = Some(Hold {
            method,
            endpoint,
            entered,
            release: held,
        });
        (entry, release)
    }
}

impl crate::sync::SyncTransport for Reachable {
    fn execute(
        &self,
        request: crate::sync::SyncHttpRequest,
    ) -> Result<crate::sync::SyncHttpResponse, crate::sync::SyncTransportError> {
        if self.down.load(std::sync::atomic::Ordering::SeqCst) {
            return Err(crate::sync::SyncTransportError::Offline);
        }
        let holds = self
            .hold
            .lock()
            .expect("hold")
            .as_ref()
            .is_some_and(|hold| {
                request.method == hold.method && request.url.ends_with(hold.endpoint)
            });
        let reply = self.server.execute(request);
        if holds {
            let hold = self.hold.lock().expect("hold").take().expect("hold");
            hold.entered.send(()).expect("entered");
            hold.release.recv().expect("released");
        }
        reply
    }
}

struct RemovalRun {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<crate::sync::SyncService>,
    server: Arc<FakeServer>,
    transport: Arc<Reachable>,
    protector: Arc<FakeProtector>,
    pause: Arc<RecordingPause>,
    session: Arc<VaultSession>,
    directory: crate::test_support::TestDir,
}

fn removal_run() -> RemovalRun {
    removal_run_with(None)
}

fn removal_run_with(extra_pause: Option<Arc<ReleasingPause>>) -> RemovalRun {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let transport = Arc::new(Reachable {
        server: Arc::clone(&server),
        down: std::sync::atomic::AtomicBool::new(false),
        hold: Mutex::new(None),
    });
    let protector = FakeProtector::new();
    let pause = RecordingPause::new();
    let used: Arc<dyn crate::sync::Pause> = match extra_pause {
        Some(releasing) => releasing,
        None => pause.clone(),
    };
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport.clone(),
        protector.clone(),
        used,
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
    let conflicts = sesame_sync::conflict_backup::backup_dir(&inner(&service).dir);
    std::fs::create_dir_all(&conflicts).expect("conflict folder");
    std::fs::write(conflicts.join("fictional-copy.sesame"), b"fictional copy").expect("copy");
    RemovalRun {
        world,
        service,
        server,
        transport,
        protector,
        pause,
        session,
        directory,
    }
}

fn removed_with(sync: SyncLeaveResult) -> RemovalOutcome {
    RemovalOutcome {
        sync,
        vault: VaultRemoval::Removed,
    }
}

fn sync_files(service: &Arc<crate::sync::SyncService>) -> usize {
    std::fs::read_dir(&inner(service).dir)
        .map(|entries| entries.count())
        .unwrap_or(0)
}

fn posted(server: &Arc<FakeServer>, method: &str, endpoint: &str) -> bool {
    server
        .requests()
        .iter()
        .any(|request| request.method == method && request.endpoint() == endpoint)
}

#[test]
fn removing_the_local_vault_leaves_sync_and_deletes_every_sync_file_and_the_device_key() {
    let run = removal_run();
    assert!(sync_files(&run.service) > 0);

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::Left));
    assert!(!run.directory.root().exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(run
        .protector
        .deleted
        .load(std::sync::atomic::Ordering::SeqCst));
    assert!(posted(&run.server, "POST", "/v1/sync/devices/remove"));
    assert!(posted(&run.server, "DELETE", "/v1/desktop/connection"));
    assert_eq!(run.world.lock().expect("world").device_state, "none");
    let local = run.service.local_status();
    assert!(!local.enrolled && !local.joined && !local.identity_present);
}

#[test]
fn removing_the_local_vault_without_a_server_still_deletes_every_sync_file() {
    let run = removal_run();
    run.transport
        .down
        .store(true, std::sync::atomic::Ordering::SeqCst);
    let requests = run.server.requests().len();

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotReached));
    assert!(!run.directory.root().exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(run
        .protector
        .deleted
        .load(std::sync::atomic::Ordering::SeqCst));
    assert_eq!(run.server.requests().len(), requests);
    assert_eq!(run.world.lock().expect("world").device_state, "approved");
}

#[test]
fn a_wrong_password_removes_neither_the_vault_nor_sync() {
    let run = removal_run();
    let files_before = sync_files(&run.service);
    let requests = run.server.requests().len();

    let result = run.session.delete_local_vault(
        b"fictional-wrong-password-00".to_vec(),
        Some(Arc::clone(&run.service)),
    );

    assert_eq!(result, Err(crate::error::MobileError::PasswordIncorrect));
    assert!(run.directory.path("vault.sesame").exists());
    assert_eq!(sync_files(&run.service), files_before);
    assert!(!run
        .protector
        .deleted
        .load(std::sync::atomic::Ordering::SeqCst));
    assert_eq!(run.server.requests().len(), requests);
}

#[test]
fn a_vault_made_after_removing_the_old_one_is_not_joined_and_uploads_nothing() {
    let run = removal_run();
    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");
    let (fresh, _fresh_directory) = another_vault("Fictional fresh vault");
    let posts = snapshot_posts(&run.server);

    let result = run.service.sync_now(Arc::clone(&fresh));

    assert!(matches!(
        result,
        Err(SyncFailure::NotEnrolled | SyncFailure::NotConfigured)
    ));
    assert_eq!(snapshot_posts(&run.server), posts);
}

#[test]
fn a_sync_run_that_never_ends_does_not_stop_the_removal() {
    let run = removal_run();
    let held = inner(&run.service)
        .coordinator
        .begin_manual()
        .expect("held");

    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    drop(held);
    assert_eq!(run.pause.slept().len(), 480);
    assert_eq!(sync_files(&run.service), 0);
    assert!(!run.directory.root().exists());
}

struct ReleasingPause {
    held: Mutex<Option<sesame_sync::coordinator::ManualRun>>,
    pauses: std::sync::atomic::AtomicUsize,
}

impl crate::sync::Pause for ReleasingPause {
    fn pause(&self, _duration: std::time::Duration) {
        self.pauses
            .fetch_add(1, std::sync::atomic::Ordering::SeqCst);
        drop(self.held.lock().expect("held").take());
    }
}

#[test]
fn removal_waits_for_a_running_sync_check_to_finish_first() {
    let releasing = Arc::new(ReleasingPause {
        held: Mutex::new(None),
        pauses: std::sync::atomic::AtomicUsize::new(0),
    });
    let run = removal_run_with(Some(Arc::clone(&releasing)));
    *releasing.held.lock().expect("held") = Some(
        inner(&run.service)
            .coordinator
            .begin_manual()
            .expect("held"),
    );

    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(
        releasing.pauses.load(std::sync::atomic::Ordering::SeqCst),
        1
    );
    assert!(inner(&run.service).coordinator.begin_manual().is_some());
    assert_eq!(sync_files(&run.service), 0);
    assert!(posted(&run.server, "POST", "/v1/sync/devices/remove"));
}

#[test]
fn removal_says_the_phone_is_not_in_sync_when_it_never_joined() {
    let run = removal_run();
    files::remove_state(&inner(&run.service).dir).expect("state forgotten");
    let requests = run.server.requests().len();

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotInSync));
    assert!(!posted(&run.server, "POST", "/v1/sync/devices/remove"));
    assert!(run.server.requests().len() > requests);
    assert_eq!(sync_files(&run.service), 0);
}

#[test]
fn removal_says_the_leave_did_not_reach_the_server_when_the_server_refuses_it() {
    let run = removal_run();
    run.world.lock().expect("world").overrides.push((
        "POST",
        "/v1/sync/devices/remove",
        FakeReply::json(403, json!({"error":{"code":"sync_refused"}})),
    ));

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotReached));
    assert!(posted(&run.server, "POST", "/v1/sync/devices/remove"));
    assert_eq!(run.world.lock().expect("world").device_state, "approved");
    assert!(!run.directory.root().exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(run
        .protector
        .deleted
        .load(std::sync::atomic::Ordering::SeqCst));
}

#[test]
fn removal_says_the_leave_did_not_reach_the_server_when_this_phone_has_no_identity() {
    let run = removal_run();
    files::remove_identity(&inner(&run.service).dir).expect("identity forgotten");

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotReached));
    assert!(!posted(&run.server, "POST", "/v1/sync/devices/remove"));
    assert_eq!(sync_files(&run.service), 0);
}

#[test]
fn a_wrong_password_returns_no_leave_result_and_sends_no_leave() {
    let run = removal_run();

    let result = run.session.delete_local_vault(
        b"fictional-wrong-password-00".to_vec(),
        Some(Arc::clone(&run.service)),
    );

    assert_eq!(result, Err(crate::error::MobileError::PasswordIncorrect));
    assert!(!posted(&run.server, "POST", "/v1/sync/devices/remove"));
    assert!(!posted(&run.server, "DELETE", "/v1/desktop/connection"));
    assert!(!inner(&run.service).retirement.is_retired());
}

fn late_run_held_at(
    method: &'static str,
    endpoint: &'static str,
) -> (
    RemovalRun,
    std::thread::JoinHandle<()>,
    std::sync::mpsc::Sender<()>,
) {
    let run = removal_run();
    let (entered, release) = run.transport.hold_next(method, endpoint);
    let late = {
        let service = Arc::clone(&run.service);
        let session = Arc::clone(&run.session);
        std::thread::spawn(move || {
            let _ = service.sync_now(session);
        })
    };
    entered
        .recv_timeout(std::time::Duration::from_secs(30))
        .expect("the run reached the held request");
    (run, late, release)
}

#[test]
fn a_sync_run_that_outlives_the_wait_writes_no_file_after_the_removal_finished() {
    let (run, late, release) = late_run_held_at("POST", "/v1/sync/checkpoints");

    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");
    assert_eq!(run.pause.slept().len(), 480);
    assert_eq!(sync_files(&run.service), 0);
    let created = run
        .protector
        .created
        .load(std::sync::atomic::Ordering::SeqCst);

    release.send(()).expect("released");
    late.join().expect("the late run ended");

    assert_eq!(sync_files(&run.service), 0);
    assert!(!files::state_path(&inner(&run.service).dir).exists());
    assert!(!files::meta_path(&inner(&run.service).dir).exists());
    assert_eq!(
        run.protector
            .created
            .load(std::sync::atomic::Ordering::SeqCst),
        created
    );
    assert!(!run.protector.has_key());
}

#[test]
fn a_sync_run_that_outlives_the_wait_sends_nothing_after_the_removal_finished() {
    let (run, late, release) = late_run_held_at("GET", "/v1/sync/state");

    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");
    let sent = run.server.requests().len();

    release.send(()).expect("released");
    late.join().expect("the late run ended");

    assert_eq!(run.server.requests().len(), sent);
}

#[test]
fn a_finished_removal_refuses_every_later_sync_write() {
    let run = removal_run();
    let state = state_of(&run.service);
    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert!(crate::sync::transfer::save_state(inner(&run.service), &state).is_err());
    assert!(files::write_meta(inner(&run.service), 1).is_err());
    assert!(inner(&run.service).protector.protect(vec![1]).is_err());
    assert!(inner(&run.service).protector.create_key().is_err());
    assert_eq!(sync_files(&run.service), 0);
}

#[test]
fn linking_again_after_a_removal_lets_sync_write_again() {
    let run = removal_run();
    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    run.service
        .link_official("b".repeat(32), "Android phone".to_string())
        .expect("linked again");

    assert!(run.service.local_status().enrolled);
    assert!(!inner(&run.service).retirement.is_retired());
    assert!(files::write_meta(inner(&run.service), 1).is_ok());
}

#[test]
fn linking_while_a_late_run_still_holds_sync_keeps_the_removal_final() {
    let run = removal_run();
    let held = inner(&run.service)
        .coordinator
        .begin_manual()
        .expect("held");
    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    let linked = run
        .service
        .link_official("b".repeat(32), "Android phone".to_string());

    assert!(linked.is_err());
    assert!(inner(&run.service).retirement.is_retired());
    assert_eq!(sync_files(&run.service), 0);
    drop(held);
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

#[derive(Clone, Copy)]
enum EditMoment {
    AfterDecision,
    DuringDownload,
}

const EDIT_DURING_PULL: &str = "Fictional edit made during the pull";

struct EditedPull {
    service: Arc<crate::sync::SyncService>,
    server: Arc<FakeServer>,
    session: Arc<VaultSession>,
    head_before: u64,
    first: Result<crate::sync::SyncRunStatus, SyncFailure>,
    _directory: crate::test_support::TestDir,
}

fn pull_with_an_edit(moment: EditMoment) -> EditedPull {
    let world = RoutineWorld::new();
    let mut payload = fixture_payload();
    world.lock().expect("world").add_payload(&payload);
    payload.vault_name = "Fictional pulled vault".to_string();
    payload.revision += 1;
    world.lock().expect("world").add_payload(&payload);
    let keys = world.lock().expect("world").keys.clone();
    let editing: Arc<Mutex<Option<Arc<VaultSession>>>> = Arc::new(Mutex::new(None));
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let editing = Arc::clone(&editing);
        move |request| {
            if request.method == "GET" && request.endpoint() == "/v1/sync/snapshot" {
                if let Some(session) = editing.lock().expect("editing").take() {
                    rename(&session, EDIT_DURING_PULL);
                }
            }
            world.lock().expect("world").handle(request)
        }
    });
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        server.clone(),
        FakeProtector::new(),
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
    let head_before = state_of(&service).head_revision();
    match moment {
        EditMoment::AfterDecision => {
            let editor = Arc::clone(&session);
            crate::sync::transfer::AFTER_LOCAL_DECISION.with(|slot| {
                *slot.borrow_mut() = Some(Box::new(move || rename(&editor, EDIT_DURING_PULL)));
            });
        }
        EditMoment::DuringDownload => {
            *editing.lock().expect("editing") = Some(Arc::clone(&session));
        }
    }

    let first = service.sync_now(Arc::clone(&session));

    assert!(crate::sync::transfer::AFTER_LOCAL_DECISION.with(|slot| slot.borrow().is_none()));
    EditedPull {
        service,
        server,
        session,
        head_before,
        first,
        _directory: directory,
    }
}

#[test]
fn an_edit_committed_right_after_the_no_change_decision_stops_the_pull() {
    let pull = pull_with_an_edit(EditMoment::AfterDecision);

    assert_eq!(pull.first, Err(SyncFailure::VaultChanged));
    assert_eq!(pull.session.vault_name().expect("name"), EDIT_DURING_PULL);
    assert_eq!(state_of(&pull.service).head_revision(), pull.head_before);
    assert_eq!(snapshot_posts(&pull.server), 0);
}

#[test]
fn an_edit_made_while_the_snapshot_downloads_is_kept_and_later_conflicts() {
    for moment in [EditMoment::AfterDecision, EditMoment::DuringDownload] {
        let pull = pull_with_an_edit(moment);

        assert_eq!(pull.first, Err(SyncFailure::VaultChanged));
        assert_eq!(pull.session.vault_name().expect("name"), EDIT_DURING_PULL);
        let second = pull
            .service
            .sync_now(Arc::clone(&pull.session))
            .expect("sync");
        assert_eq!(second.outcome, SyncOutcome::Conflict);
        assert_eq!(pull.session.vault_name().expect("name"), EDIT_DURING_PULL);
        assert_eq!(snapshot_posts(&pull.server), 0);
    }
}

fn seal_next_revision_under_another_key(world: &Arc<Mutex<RoutineWorld>>, name: &str) {
    let mut sealed_elsewhere = world.lock().expect("world");
    sealed_elsewhere.vault_key = [9u8; 32];
    let mut next = fixture_payload();
    next.vault_name = name.to_string();
    next.revision += 2;
    sealed_elsewhere.add_payload(&next);
}

#[test]
fn a_snapshot_that_does_not_authenticate_says_the_synced_data_could_not_be_opened() {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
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
    seal_next_revision_under_another_key(&world, "Fictional sealed under another key");
    let digest_before = local_digest(&session);

    let result = service.sync_now(Arc::clone(&session));

    assert_eq!(result, Err(SyncFailure::SyncedDataUnopenable));
    assert!(SyncFailure::SyncedDataUnopenable
        .to_string()
        .contains("could not open the synced data"));
    assert_ne!(
        SyncFailure::SyncedDataUnopenable.to_string(),
        SyncFailure::StorageFailed.to_string()
    );
    assert_eq!(local_digest(&session), digest_before);
    assert_eq!(
        session.vault_name().expect("name"),
        crate::fixtures::FIXTURE_VAULT_NAME
    );
    assert_eq!(state_of(&service).head_revision(), 1);
    assert_eq!(snapshot_posts(&server), 0);
    assert_eq!(backup_count(&service), 0);
}

#[test]
fn a_conflict_over_a_snapshot_that_does_not_authenticate_writes_no_copy_and_sends_nothing() {
    for choice in [
        SyncConflictChoice::ThisDevice,
        SyncConflictChoice::OtherDevice,
    ] {
        let run = conflicted();
        seal_next_revision_under_another_key(&run.world, "Fictional sealed under another key");
        let digest_before = local_digest(&run.session);

        let result = run
            .service
            .sync_resolve_conflict(Arc::clone(&run.session), choice);
        let details = run.service.sync_conflict_details(Arc::clone(&run.session));

        assert_eq!(result.err(), Some(SyncFailure::SyncedDataUnopenable));
        assert_eq!(details.err(), Some(SyncFailure::SyncedDataUnopenable));
        assert_eq!(local_digest(&run.session), digest_before);
        assert_eq!(backup_count(&run.service), 0);
        assert_eq!(snapshot_posts(&run.server), 0);
        assert_eq!(state_of(&run.service).head_revision(), 1);
        assert_eq!(state_of(&run.service).pending_upload, None);
    }
}

const EDIT_AT_A_LOCK: &str = "Fictional edit made just before a session lock";

struct LockedPull {
    service: Arc<crate::sync::SyncService>,
    server: Arc<FakeServer>,
    session: Arc<VaultSession>,
    fired: bool,
    first: Result<crate::sync::SyncRunStatus, SyncFailure>,
    _directory: crate::test_support::TestDir,
}

fn pull_with_an_edit_before_lock(nth: usize) -> LockedPull {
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
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    let calls = std::rc::Rc::new(std::cell::Cell::new(0usize));
    let fired = std::rc::Rc::new(std::cell::Cell::new(false));
    {
        let calls = std::rc::Rc::clone(&calls);
        let fired = std::rc::Rc::clone(&fired);
        let editor = Arc::clone(&session);
        crate::session::BEFORE_LOCK.with(|slot| {
            *slot.borrow_mut() = Some(Box::new(move || {
                calls.set(calls.get() + 1);
                if calls.get() == nth {
                    fired.set(true);
                    rename(&editor, EDIT_AT_A_LOCK);
                }
            }));
        });
    }
    let first = service.sync_now(Arc::clone(&session));
    crate::session::BEFORE_LOCK.with(|slot| *slot.borrow_mut() = None);
    LockedPull {
        service,
        server,
        session,
        fired: fired.get(),
        first,
        _directory: directory,
    }
}

#[test]
fn no_edit_is_lost_when_it_lands_before_any_session_lock_of_a_pull() {
    let mut fired_runs = 0;
    for nth in 1..=30 {
        let pull = pull_with_an_edit_before_lock(nth);
        if !pull.fired {
            continue;
        }
        fired_runs += 1;
        assert_eq!(
            pull.session.vault_name().expect("name"),
            EDIT_AT_A_LOCK,
            "edit lost by the first run, before lock {nth}, result {:?}",
            pull.first
        );
        assert_eq!(snapshot_posts(&pull.server), 0, "lock {nth}");
        let second = pull.service.sync_now(Arc::clone(&pull.session));
        assert_eq!(
            pull.session.vault_name().expect("name"),
            EDIT_AT_A_LOCK,
            "edit lost by the second run, before lock {nth}, result {second:?}"
        );
        assert!(
            matches!(&second, Ok(status) if status.outcome != SyncOutcome::Pulled),
            "lock {nth}: {second:?}"
        );
    }
    assert!(fired_runs >= 5, "the hook fired in only {fired_runs} runs");
}

const EDIT_AT_A_RESOLUTION_LOCK: &str = "Fictional edit made during a resolution";

fn backup_vault_names(service: &Arc<crate::sync::SyncService>) -> Vec<String> {
    let directory = sesame_sync::conflict_backup::backup_dir(&inner(service).dir);
    let key = fixture_key();
    std::fs::read_dir(&directory)
        .map(|entries| {
            entries
                .flatten()
                .filter_map(|entry| {
                    sesame_sync::conflict_backup::read_verified(&entry.path(), &key)
                        .ok()
                        .map(|copy| copy.payload.payload().vault_name.clone())
                })
                .collect()
        })
        .unwrap_or_default()
}

fn resolve_with_an_edit_before_lock(
    choice: SyncConflictChoice,
    nth: usize,
) -> (bool, Option<SyncFailure>, ConflictRun) {
    let run = conflicted();
    let calls = std::rc::Rc::new(std::cell::Cell::new(0usize));
    let fired = std::rc::Rc::new(std::cell::Cell::new(false));
    {
        let calls = std::rc::Rc::clone(&calls);
        let fired = std::rc::Rc::clone(&fired);
        let editor = Arc::clone(&run.session);
        crate::session::BEFORE_LOCK.with(|slot| {
            *slot.borrow_mut() = Some(Box::new(move || {
                calls.set(calls.get() + 1);
                if calls.get() == nth {
                    fired.set(true);
                    rename(&editor, EDIT_AT_A_RESOLUTION_LOCK);
                }
            }));
        });
    }
    let outcome = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), choice);
    crate::session::BEFORE_LOCK.with(|slot| *slot.borrow_mut() = None);
    (fired.get(), outcome.err(), run)
}

#[test]
fn an_edit_made_during_a_resolution_is_kept_or_copied_at_every_session_lock() {
    let mut fired_runs = 0;
    for nth in 1..=30 {
        let (fired, error, run) =
            resolve_with_an_edit_before_lock(SyncConflictChoice::OtherDevice, nth);
        if !fired {
            continue;
        }
        fired_runs += 1;
        let name = run.session.vault_name().expect("name");
        let kept = name == EDIT_AT_A_RESOLUTION_LOCK;
        let copied = backup_vault_names(&run.service)
            .iter()
            .any(|copy| copy == EDIT_AT_A_RESOLUTION_LOCK);
        assert!(
            kept || copied,
            "edit lost before lock {nth}: vault {name:?}, error {error:?}"
        );
    }
    assert!(fired_runs >= 4, "the hook fired in only {fired_runs} runs");
}

#[test]
fn keeping_this_device_never_replaces_the_local_vault_at_any_session_lock() {
    let mut fired_runs = 0;
    for nth in 1..=30 {
        let (fired, error, run) =
            resolve_with_an_edit_before_lock(SyncConflictChoice::ThisDevice, nth);
        if !fired {
            continue;
        }
        fired_runs += 1;
        assert_eq!(
            run.session.vault_name().expect("name"),
            EDIT_AT_A_RESOLUTION_LOCK,
            "lock {nth}, error {error:?}"
        );
    }
    assert!(fired_runs >= 4, "the hook fired in only {fired_runs} runs");
}

#[test]
fn a_different_vault_writes_no_recovery_copy_before_it_is_refused() {
    for choice in [
        SyncConflictChoice::ThisDevice,
        SyncConflictChoice::OtherDevice,
    ] {
        let run = conflicted();
        run.session
            .with_core(|core| {
                let mut changed = core.open_payload()?.clone();
                changed.vault_id = Some("fictional-other-vault-id".to_string());
                core.commit(changed)
            })
            .expect("vault replaced under the same key");
        let before = backup_count(&run.service);

        let result = run
            .service
            .sync_resolve_conflict(Arc::clone(&run.session), choice);

        assert!(matches!(result, Err(SyncFailure::OtherVault)), "{result:?}");
        assert_eq!(backup_count(&run.service), before);
    }
}

const SECOND_REVISION_NAME: &str = "Fictional second revision";

fn killed_between_the_vault_commit_and_the_state_save(
    edit_local: impl FnOnce(&mut VaultPayload),
) -> ConflictRun {
    let world = RoutineWorld::new();
    let mut remote = fixture_payload();
    world.lock().expect("world").add_payload(&remote);
    remote.vault_name = SECOND_REVISION_NAME.to_string();
    remote.revision += 1;
    world.lock().expect("world").add_payload(&remote);
    let (service, server, protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    session
        .with_core(|core| {
            let mut committed = core.open_payload()?.clone();
            committed.vault_name = SECOND_REVISION_NAME.to_string();
            edit_local(&mut committed);
            core.commit(committed)
        })
        .expect("the vault commit that landed before the kill");
    ConflictRun {
        world,
        service,
        server,
        protector,
        session,
        directory,
    }
}

#[test]
fn a_vault_with_the_same_changes_as_the_newer_snapshot_is_settled_without_asking() {
    let run = killed_between_the_vault_commit_and_the_state_save(|_| {});
    assert_eq!(state_of(&run.service).head_revision(), 1);

    let status = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(
        run.session.vault_name().expect("name"),
        SECOND_REVISION_NAME
    );
    assert_eq!(state_of(&run.service).head_revision(), 2);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(backup_count(&run.service), 0);
    let next = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");
    assert_eq!(next.outcome, SyncOutcome::UpToDate);
}

#[test]
fn a_vault_that_differs_from_the_newer_snapshot_only_in_use_times_keeps_its_use_times() {
    let run = killed_between_the_vault_commit_and_the_state_save(|payload| {
        payload.entries[0].last_used_at = Some(1_900_000_000);
    });
    let used_at = |session: &Arc<VaultSession>| {
        session
            .with_core(|core| Ok(core.open_payload()?.entries[0].last_used_at))
            .expect("payload")
    };
    assert_eq!(used_at(&run.session), Some(1_900_000_000));

    let status = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(used_at(&run.session), Some(1_900_000_000));
    assert_eq!(snapshot_posts(&run.server), 0);
}

#[test]
fn a_vault_that_differs_from_the_newer_snapshot_in_one_item_stays_a_conflict() {
    let run = killed_between_the_vault_commit_and_the_state_save(|payload| {
        payload.entries[0].title = "Fictional retitled login".to_string();
    });

    let status = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Conflict);
    let title = run
        .session
        .with_core(|core| Ok(core.open_payload()?.entries[0].title.clone()))
        .expect("payload");
    assert_eq!(title, "Fictional retitled login");
    assert_eq!(state_of(&run.service).head_revision(), 1);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(backup_count(&run.service), 0);
}

#[test]
fn an_edit_made_after_the_same_changes_were_found_is_kept_and_asked_about() {
    let run = killed_between_the_vault_commit_and_the_state_save(|_| {});
    let editor = Arc::clone(&run.session);
    crate::sync::transfer::AFTER_LOCAL_DECISION.with(|slot| {
        *slot.borrow_mut() = Some(Box::new(move || rename(&editor, EDIT_DURING_PULL)));
    });

    let first = run.service.sync_now(Arc::clone(&run.session));
    let second = run.service.sync_now(Arc::clone(&run.session));

    assert_eq!(first, Err(SyncFailure::VaultChanged));
    assert_eq!(run.session.vault_name().expect("name"), EDIT_DURING_PULL);
    assert_eq!(second.expect("sync").outcome, SyncOutcome::Conflict);
    assert_eq!(run.session.vault_name().expect("name"), EDIT_DURING_PULL);
    assert_eq!(state_of(&run.service).head_revision(), 1);
    assert_eq!(snapshot_posts(&run.server), 0);
}

const EDIT_AT_A_SETTLE_LOCK: &str = "Fictional edit made before a lock of a settle";

fn settle_with_an_edit_before_lock(
    nth: usize,
) -> (
    bool,
    Result<crate::sync::SyncRunStatus, SyncFailure>,
    ConflictRun,
) {
    let run = killed_between_the_vault_commit_and_the_state_save(|_| {});
    let calls = std::rc::Rc::new(std::cell::Cell::new(0usize));
    let fired = std::rc::Rc::new(std::cell::Cell::new(false));
    {
        let calls = std::rc::Rc::clone(&calls);
        let fired = std::rc::Rc::clone(&fired);
        let editor = Arc::clone(&run.session);
        crate::session::BEFORE_LOCK.with(|slot| {
            *slot.borrow_mut() = Some(Box::new(move || {
                calls.set(calls.get() + 1);
                if calls.get() == nth {
                    fired.set(true);
                    rename(&editor, EDIT_AT_A_SETTLE_LOCK);
                }
            }));
        });
    }
    let first = run.service.sync_now(Arc::clone(&run.session));
    crate::session::BEFORE_LOCK.with(|slot| *slot.borrow_mut() = None);
    (fired.get(), first, run)
}

#[test]
fn no_edit_is_lost_when_it_lands_before_any_session_lock_of_a_settle() {
    let mut fired_runs = 0;
    for nth in 1..=30 {
        let (fired, first, run) = settle_with_an_edit_before_lock(nth);
        if !fired {
            continue;
        }
        fired_runs += 1;
        assert_eq!(
            run.session.vault_name().expect("name"),
            EDIT_AT_A_SETTLE_LOCK,
            "edit lost by the first run, before lock {nth}, result {first:?}"
        );
        assert_eq!(snapshot_posts(&run.server), 0, "lock {nth}");
        let second = run.service.sync_now(Arc::clone(&run.session));
        assert_eq!(
            run.session.vault_name().expect("name"),
            EDIT_AT_A_SETTLE_LOCK,
            "edit lost by the second run, before lock {nth}, result {second:?}"
        );
        assert!(
            matches!(&second, Ok(status) if status.outcome == SyncOutcome::Conflict),
            "lock {nth}: first {first:?}, second {second:?}"
        );
        assert_eq!(
            snapshot_posts(&run.server),
            0,
            "lock {nth} after the second run"
        );
    }
    assert!(fired_runs >= 5, "the hook fired in only {fired_runs} runs");
}

fn running_as_root() -> bool {
    std::fs::read_to_string("/proc/self/status")
        .ok()
        .and_then(|text| {
            text.lines()
                .find(|line| line.starts_with("Uid:"))
                .map(str::to_owned)
        })
        .is_some_and(|line| line.split_whitespace().nth(2) == Some("0"))
}

fn set_mode(path: &std::path::Path, mode: u32) {
    use std::os::unix::fs::PermissionsExt;
    std::fs::set_permissions(path, std::fs::Permissions::from_mode(mode)).expect("mode");
}

fn restarted(run: &RemovalRun) -> Arc<crate::sync::SyncService> {
    let keys = run.world.lock().expect("world").keys.clone();
    let transport: Arc<dyn crate::sync::SyncTransport> = run.transport.clone();
    let protector: Arc<dyn crate::sync::SyncDeviceProtector> = run.protector.clone();
    crate::sync::SyncService::build(
        inner(&run.service).dir.to_string_lossy().into_owned(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protector,
        RecordingPause::new(),
    )
    .expect("service after a restart")
}

fn remove_again_after_a_restart(run: &RemovalRun) -> RemovalOutcome {
    run.session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(restarted(run)))
        .expect("removal after the restart")
}

fn assert_nothing_is_left(run: &RemovalRun, outcome: RemovalOutcome) {
    assert_eq!(outcome.vault, VaultRemoval::Removed);
    assert!(!run.directory.path("vault.sesame").exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(!run.protector.has_key());
}

#[test]
fn the_vault_is_still_on_the_phone_while_the_token_revoke_is_pending() {
    let run = removal_run();
    let (entered, release) = run.transport.hold_next("DELETE", "/v1/desktop/connection");
    let worker = {
        let service = Arc::clone(&run.service);
        let session = Arc::clone(&run.session);
        std::thread::spawn(move || {
            session.delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(service))
        })
    };
    entered
        .recv_timeout(std::time::Duration::from_secs(30))
        .expect("the removal reached the token revoke");
    let vault_kept = run.directory.path("vault.sesame").exists();
    let leftover = sync_files(&run.service);
    release.send(()).expect("released");
    let outcome = worker.join().expect("thread").expect("removed");

    assert!(vault_kept);
    assert!(leftover > 0);
    assert_nothing_is_left(&run, outcome);
}

#[test]
fn a_kill_after_the_server_calls_leaves_the_vault_and_the_next_removal_finishes() {
    let run = removal_run();
    let removal =
        crate::sync::removal::begin(inner(&run.service), &run.session, PASSWORD.as_bytes());
    drop(removal);

    assert!(run.directory.path("vault.sesame").exists());
    assert!(sync_files(&run.service) > 0);
    assert!(run.protector.has_key());
    let outcome = remove_again_after_a_restart(&run);

    assert_nothing_is_left(&run, outcome);
}

#[test]
fn a_kill_after_the_sync_files_are_wiped_leaves_the_vault_and_the_next_removal_finishes() {
    let run = removal_run();
    let removal =
        crate::sync::removal::begin(inner(&run.service), &run.session, PASSWORD.as_bytes());
    assert!(removal.wipe_files());
    drop(removal);

    assert!(run.directory.path("vault.sesame").exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(run.protector.has_key());
    let outcome = remove_again_after_a_restart(&run);

    assert_nothing_is_left(&run, outcome);
}

#[test]
fn a_kill_after_the_device_key_is_deleted_leaves_the_vault_and_the_next_removal_finishes() {
    let run = removal_run();
    let removal =
        crate::sync::removal::begin(inner(&run.service), &run.session, PASSWORD.as_bytes());
    assert!(removal.wipe());
    drop(removal);

    assert!(run.directory.path("vault.sesame").exists());
    assert_eq!(sync_files(&run.service), 0);
    assert!(!run.protector.has_key());
    let outcome = remove_again_after_a_restart(&run);

    assert_nothing_is_left(&run, outcome);
}

#[test]
fn a_failed_sync_wipe_keeps_the_vault_and_the_key_so_the_next_removal_finishes() {
    assert!(
        !running_as_root(),
        "this test needs a user that file permissions bind"
    );
    let run = removal_run();
    let conflicts = sesame_sync::conflict_backup::backup_dir(&inner(&run.service).dir);
    set_mode(&conflicts, 0o555);

    let first = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("answered");
    set_mode(&conflicts, 0o755);

    assert_eq!(
        first,
        RemovalOutcome {
            sync: SyncLeaveResult::Left,
            vault: VaultRemoval::SyncNotWiped,
        }
    );
    assert!(run.directory.path("vault.sesame").exists());
    assert!(!run.session.is_locked());
    assert!(run.protector.has_key());
    let second = remove_again_after_a_restart(&run);

    assert_nothing_is_left(&run, second);
}

#[test]
fn a_failed_vault_deletion_says_sync_is_gone_and_the_vault_is_kept() {
    assert!(
        !running_as_root(),
        "this test needs a user that file permissions bind"
    );
    let run = removal_run();
    set_mode(&run.directory.root(), 0o555);

    let outcome = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("answered");
    set_mode(&run.directory.root(), 0o755);

    assert_eq!(
        outcome,
        RemovalOutcome {
            sync: SyncLeaveResult::Left,
            vault: VaultRemoval::Kept,
        }
    );
    assert!(run.directory.path("vault.sesame").exists());
    assert_eq!(run.world.lock().expect("world").device_state, "none");
    assert_eq!(sync_files(&run.service), 0);
    assert!(!run.protector.has_key());
}

#[test]
fn a_vault_folder_that_cannot_be_removed_after_the_vault_file_is_gone_is_reported() {
    assert!(
        !running_as_root(),
        "this test needs a user that file permissions bind"
    );
    let outer = crate::test_support::TestDir::new();
    let folder = outer.path("vault");
    std::fs::create_dir(&folder).expect("vault folder");
    let path = folder.join("vault.sesame");
    std::fs::write(&path, crate::test_support::fixture_bytes()).expect("vault");
    let session = VaultSession::unlock(
        path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    set_mode(&outer.root(), 0o555);

    let outcome = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), None)
        .expect("answered");
    set_mode(&outer.root(), 0o755);

    assert_eq!(
        outcome,
        RemovalOutcome {
            sync: SyncLeaveResult::NotInSync,
            vault: VaultRemoval::LeftoverFiles,
        }
    );
    assert!(!path.exists());
}

#[test]
fn an_enrolled_phone_that_never_joined_is_told_when_the_token_revoke_missed_the_server() {
    let run = removal_run();
    files::remove_state(&inner(&run.service).dir).expect("state forgotten");
    run.transport
        .down
        .store(true, std::sync::atomic::Ordering::SeqCst);

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotReached));
}

#[test]
fn a_phone_with_no_link_at_all_is_not_told_the_server_was_missed() {
    let run = removal_run();
    files::remove_state(&inner(&run.service).dir).expect("state forgotten");
    files::remove_connection(inner(&run.service)).expect("link forgotten");
    run.transport
        .down
        .store(true, std::sync::atomic::Ordering::SeqCst);

    let left = run
        .session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&run.service)))
        .expect("removed");

    assert_eq!(left, removed_with(SyncLeaveResult::NotInSync));
}

struct KeyThatStays(Arc<FakeProtector>);

impl crate::sync::SyncDeviceProtector for KeyThatStays {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::protect(&*self.0, plaintext)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::unprotect(&*self.0, blob)
    }

    fn ensure_available(&self) -> Result<(), crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::ensure_available(&*self.0)
    }

    fn create_key(&self) -> Result<(), crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::create_key(&*self.0)
    }

    fn delete_key(&self) -> Result<bool, crate::sync::SyncProtectionError> {
        Ok(false)
    }
}

fn a_phone_that_used_sync_whose_key_stays() -> (
    Arc<crate::sync::SyncService>,
    Arc<VaultSession>,
    crate::test_support::TestDir,
    Arc<FakeProtector>,
) {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let protector = FakeProtector::new();
    let transport: Arc<dyn crate::sync::SyncTransport> = server.clone();
    let protection: Arc<dyn crate::sync::SyncDeviceProtector> =
        Arc::new(KeyThatStays(protector.clone()));
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protection,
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
    (service, session, directory, protector)
}

#[test]
fn a_keystore_key_that_survives_the_delete_call_is_not_reported_as_removed() {
    let (service, session, directory, protector) = a_phone_that_used_sync_whose_key_stays();

    let outcome = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(service))
        .expect("answered");

    assert!(protector.has_key());
    assert_eq!(outcome.vault, VaultRemoval::SyncNotWiped);
    assert!(directory.path("vault.sesame").exists());
}

#[test]
fn a_key_that_stays_keeps_refusing_removal_on_every_retry_for_a_phone_that_used_sync() {
    let (service, session, directory, protector) = a_phone_that_used_sync_whose_key_stays();

    let first = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&service)))
        .expect("answered");
    let files_after_the_first = sync_files(&service);
    let second = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&service)))
        .expect("answered again");

    assert_eq!(first.vault, VaultRemoval::SyncNotWiped);
    assert!(files_after_the_first > 0);
    assert_eq!(second.vault, VaultRemoval::SyncNotWiped);
    assert!(protector.has_key());
    assert!(directory.path("vault.sesame").exists());
}

#[test]
fn removal_stops_waiting_for_the_server_after_the_total_deadline_and_still_removes_everything() {
    let run = removal_run();
    inner(&run.service)
        .retirement
        .set_server_budget(std::time::Duration::from_millis(300));
    let (entered, release) = run.transport.hold_next("GET", "/v1/sync/state");
    let (done, finished) = std::sync::mpsc::channel();
    let worker = {
        let service = Arc::clone(&run.service);
        let session = Arc::clone(&run.session);
        std::thread::spawn(move || {
            let outcome = session.delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(service));
            let _ = done.send(outcome);
        })
    };
    entered
        .recv_timeout(std::time::Duration::from_secs(30))
        .expect("the removal reached the held request");

    let outcome = finished
        .recv_timeout(std::time::Duration::from_secs(10))
        .expect("the removal returned while the server request was still held");
    release.send(()).expect("released");
    worker.join().expect("thread");

    assert_nothing_is_left(&run, outcome.expect("removed"));
}

#[test]
fn every_server_call_of_a_removal_shares_one_deadline() {
    let run = removal_run();
    inner(&run.service)
        .retirement
        .set_server_budget(std::time::Duration::from_millis(300));
    let (entered, release) = run.transport.hold_next("GET", "/v1/sync/state");
    let (done, finished) = std::sync::mpsc::channel();
    let worker = {
        let service = Arc::clone(&run.service);
        let session = Arc::clone(&run.session);
        std::thread::spawn(move || {
            let outcome = session.delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(service));
            let _ = done.send(outcome);
        })
    };
    entered
        .recv_timeout(std::time::Duration::from_secs(30))
        .expect("the removal reached the held request");
    let outcome = finished
        .recv_timeout(std::time::Duration::from_secs(10))
        .expect("the removal returned");
    let requests = run.server.requests();
    release.send(()).expect("released");
    worker.join().expect("thread");

    assert_eq!(
        outcome.expect("removed"),
        removed_with(SyncLeaveResult::NotReached)
    );
    assert!(!requests.iter().any(
        |request| request.method == "DELETE" && request.endpoint() == "/v1/desktop/connection"
    ));
}

struct WatchedKeyDeletion {
    inner: Arc<FakeProtector>,
    vault_file: std::path::PathBuf,
    sync_dir: std::path::PathBuf,
    seen: Mutex<Vec<(bool, usize)>>,
}

impl WatchedKeyDeletion {
    fn note(&self) {
        let files = std::fs::read_dir(&self.sync_dir)
            .map(|entries| entries.count())
            .unwrap_or(0);
        self.seen
            .lock()
            .expect("seen")
            .push((self.vault_file.exists(), files));
    }
}

impl crate::sync::SyncDeviceProtector for WatchedKeyDeletion {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::protect(&*self.inner, plaintext)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::unprotect(&*self.inner, blob)
    }

    fn ensure_available(&self) -> Result<(), crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::ensure_available(&*self.inner)
    }

    fn create_key(&self) -> Result<(), crate::sync::SyncProtectionError> {
        crate::sync::SyncDeviceProtector::create_key(&*self.inner)
    }

    fn delete_key(&self) -> Result<bool, crate::sync::SyncProtectionError> {
        self.note();
        let deleted = crate::sync::SyncDeviceProtector::delete_key(&*self.inner);
        self.note();
        deleted
    }
}

#[test]
fn the_vault_file_is_still_there_when_the_sync_files_are_wiped_and_the_key_is_deleted() {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let (session, directory) = local_session();
    let sync_dir = super::link_tests::test_dir();
    let protector = FakeProtector::new();
    let watched = Arc::new(WatchedKeyDeletion {
        inner: protector.clone(),
        vault_file: directory.path("vault.sesame"),
        sync_dir: std::path::PathBuf::from(&sync_dir),
        seen: Mutex::new(Vec::new()),
    });
    let transport: Arc<dyn crate::sync::SyncTransport> = server.clone();
    let protection: Arc<dyn crate::sync::SyncDeviceProtector> = watched.clone();
    let service = crate::sync::SyncService::build(
        sync_dir,
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protection,
        RecordingPause::new(),
    )
    .expect("service");
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );

    let outcome = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(Arc::clone(&service)))
        .expect("removed");

    assert_eq!(outcome.vault, VaultRemoval::Removed);
    assert!(!directory.path("vault.sesame").exists());
    assert_eq!(
        *watched.seen.lock().expect("seen"),
        vec![(true, 0), (true, 0)]
    );
}

fn conflicted_removal_run() -> RemovalRun {
    let world = RoutineWorld::new();
    let mut remote = fixture_payload();
    world.lock().expect("world").add_payload(&remote);
    remote.vault_name = "Fictional other device edit".to_string();
    remote.revision += 1;
    world.lock().expect("world").add_payload(&remote);
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let transport = Arc::new(Reachable {
        server: Arc::clone(&server),
        down: std::sync::atomic::AtomicBool::new(false),
        hold: Mutex::new(None),
    });
    let protector = FakeProtector::new();
    let pause = RecordingPause::new();
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport.clone(),
        protector.clone(),
        pause.clone(),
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
    rename(&session, "Fictional local edit");
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Conflict);
    RemovalRun {
        world,
        service,
        server,
        transport,
        protector,
        pause,
        session,
        directory,
    }
}

#[test]
fn a_late_conflict_run_cannot_write_recovery_copies_after_the_sync_wipe() {
    let run = conflicted_removal_run();
    let (entered, release) = run.transport.hold_next("GET", "/v1/sync/snapshot");
    let late = {
        let service = Arc::clone(&run.service);
        let session = Arc::clone(&run.session);
        std::thread::spawn(move || {
            let _ = service.sync_resolve_conflict(session, SyncConflictChoice::OtherDevice);
        })
    };
    entered
        .recv_timeout(std::time::Duration::from_secs(30))
        .expect("the late run reached the held snapshot read");

    let removal =
        crate::sync::removal::begin(inner(&run.service), &run.session, PASSWORD.as_bytes());
    assert!(removal.wipe(), "precondition: the wipe succeeded");
    assert_eq!(
        sync_files(&run.service),
        0,
        "precondition: the Sync folder is empty after the wipe"
    );
    assert!(
        run.directory.path("vault.sesame").exists(),
        "precondition: the vault is deleted last, so it is still there"
    );
    release.send(()).expect("released");
    late.join().expect("the late run ended");
    let leftover = sync_files(&run.service);
    let outcome = run
        .session
        .with_core(|core| core.delete_local_vault(PASSWORD.as_bytes()));
    drop(removal);

    assert!(outcome.is_ok());
    assert_eq!(
        leftover, 0,
        "defect: the late run wrote recovery copies into the Sync folder after the wipe, and the vault deletion that follows does not remove them"
    );
}

#[test]
fn a_key_that_cannot_be_deleted_does_not_block_removing_a_vault_that_never_used_sync() {
    let world = RoutineWorld::new();
    world.lock().expect("world").add_payload(&fixture_payload());
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let protector = FakeProtector::new();
    let transport: Arc<dyn crate::sync::SyncTransport> = server.clone();
    let protection: Arc<dyn crate::sync::SyncDeviceProtector> =
        Arc::new(KeyThatStays(protector.clone()));
    let service = crate::sync::SyncService::build(
        super::link_tests::test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        transport,
        protection,
        RecordingPause::new(),
    )
    .expect("service");
    let (session, directory) = local_session();
    assert_eq!(
        sync_files(&service),
        0,
        "precondition: nothing of Sync exists"
    );

    let outcome = session
        .delete_local_vault(PASSWORD.as_bytes().to_vec(), Some(service))
        .expect("answered");

    assert_eq!(
        outcome.vault,
        VaultRemoval::Removed,
        "defect: a key that protects no file stops a person who never used Sync from removing the vault"
    );
    assert!(!directory.path("vault.sesame").exists());
}

fn single_field_edit_names() -> [&'static str; 13] {
    [
        "favourite",
        "notes",
        "tag",
        "username",
        "password",
        "address",
        "extra address",
        "one time code seed",
        "backup code",
        "recovery email",
        "match rule",
        "never save site",
        "removed login",
    ]
}

fn apply_single_field_edit(kind: usize, payload: &mut VaultPayload) {
    match kind {
        0 => payload.entries[0].favourite = !payload.entries[0].favourite,
        1 => payload.entries[0].notes = Some("Fictional note".to_string()),
        2 => payload.entries[0].tags.push("fictional-tag".to_string()),
        3 => payload.entries[0].username.push('x'),
        4 => payload.entries[0].password.push('x'),
        5 => payload.entries[0].url.push('x'),
        6 => payload.entries[0]
            .urls
            .push("https://fictional.example.test".to_string()),
        7 => payload.entries[0].totp = Some("JBSWY3DPEHPK3PXP".to_string()),
        8 => payload.entries[0]
            .backup_codes
            .push("fictional-code".to_string()),
        9 => payload.entries[0].recovery_email = Some("fictional@example.test".to_string()),
        10 => payload.entries[0].match_rule = sesame_core::types::MatchRule::Never,
        11 => payload
            .never_save_sites
            .push("fictional.example.test".to_string()),
        _ => {
            payload.entries.remove(0);
        }
    }
}

#[test]
fn a_real_difference_in_any_single_field_stays_a_conflict() {
    for (kind, name) in single_field_edit_names().iter().enumerate() {
        let run = killed_between_the_vault_commit_and_the_state_save(|payload| {
            apply_single_field_edit(kind, payload)
        });

        let status = run
            .service
            .sync_now(Arc::clone(&run.session))
            .expect("sync");

        assert_eq!(status.outcome, SyncOutcome::Conflict, "{name}");
        assert_eq!(state_of(&run.service).head_revision(), 1, "{name}");
        assert_eq!(snapshot_posts(&run.server), 0, "{name}");
        assert_eq!(backup_count(&run.service), 0, "{name}");
    }
}

#[test]
fn a_failed_keep_this_device_is_asked_again_and_a_retry_of_the_choice_still_uploads() {
    let run = conflicted();
    run.world.lock().expect("world").overrides.push((
        "POST",
        "/v1/sync/snapshots",
        FakeReply::json(500, json!({"error":{"code":"sync_internal"}})),
    ));
    let failed = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::ThisDevice);
    assert!(failed.is_err(), "{failed:?}");
    run.world.lock().expect("world").overrides.clear();
    let other_head = state_of(&run.service).head_revision();

    let next = run
        .service
        .sync_now(Arc::clone(&run.session))
        .expect("sync");

    assert_eq!(next.outcome, SyncOutcome::Conflict);
    assert_eq!(state_of(&run.service).head_revision(), other_head);
    let retried = run
        .service
        .sync_resolve_conflict(Arc::clone(&run.session), SyncConflictChoice::ThisDevice)
        .expect("retry of keep this device");
    assert_eq!(retried.revision, 3);
}

#[test]
fn peer_history_stops_at_the_verified_head_so_a_later_honest_version_is_not_a_fork() {
    let at = |revision: u64| Header {
        version: 3,
        vault_id: "fictional-vault".into(),
        device_id: "fictional-device".into(),
        revision,
        vault_epoch: 1,
        device_list_index: 1,
        device_list_digest: String::new(),
        previous_digest: String::new(),
        ciphertext_digest: String::new(),
        ciphertext_length: 0,
        nonce: String::new(),
        signature: String::new(),
    };

    let kept = crate::sync::transfer::headers_through_head([at(1), at(2), at(3)], Some(&at(2)));

    assert_eq!(kept, vec![at(1), at(2)]);
    assert!(crate::sync::transfer::headers_through_head([at(1)], None).is_empty());
}

fn phone_with_older_sync_code(name: &str) -> std::path::PathBuf {
    std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests/fixtures/phone-with-older-sync-code")
        .join(name)
}

#[test]
fn a_phone_that_joined_with_the_older_sync_code_keeps_syncing_after_an_update() {
    let directory = crate::test_support::TestDir::new();
    let vault = directory.path("vault.sesame");
    std::fs::copy(phone_with_older_sync_code("vault.sesame"), &vault).expect("vault");
    let session = VaultSession::unlock(
        vault.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    let vault_key = *crate::sync::sealing::session_key(&session).expect("vault key");
    let vault_id = fixture_payload().vault_id.clone().expect("vault id");
    let world = RoutineWorld::for_vault(vault_key, vault_id);
    let (service, server, _protector) = routine(&world);
    for name in [
        "service-connection.json",
        "sync-identity.sesame",
        "sync-key-check.bin",
        "sync-state.json",
        "sync-state.json.tag",
    ] {
        std::fs::copy(
            phone_with_older_sync_code(name),
            inner(&service).dir.join(name),
        )
        .expect("sync file");
    }
    let state = state_of(&service);
    {
        let mut world = world.lock().expect("world");
        world.vault_id = state.vault_id.clone();
        world.identity =
            crate::sync::sealing::checked_identity(inner(&service), &vault_key, &state)
                .expect("identity")
                .expect("identity present");
        world.list = state.list().expect("list");
        world.entries = state.entries.clone();
        let head = state.head.clone().expect("head");
        let ciphertext = std::fs::read_to_string(phone_with_older_sync_code("ciphertext.txt"))
            .expect("ciphertext");
        world.current = head.revision;
        world.ciphertexts.insert(head.revision, ciphertext);
        world.headers.push(head);
    }

    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);

    session
        .with_core(|core| core.create_folder("Made after the update").map(|_| ()))
        .expect("edit");
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(snapshot_posts(&server), 1);

    let mut remote = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    remote.vault_name = "Fictional edit on the laptop".to_string();
    remote.revision += 1;
    world.lock().expect("world").add_payload(&remote);
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::Pulled);
}
