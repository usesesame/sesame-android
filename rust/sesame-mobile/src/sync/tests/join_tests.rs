use std::sync::{Arc, Mutex};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use serde_json::json;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::VaultPayload;
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{
    add_entry, build_header, create_entry, plan_header, seal_label, NewDevice,
};
use sesame_sync::header::Header;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::pairing::ApproverIdentity;
use sesame_sync::pake::{self, Answered};
use sesame_sync::request::KeyPackageV3;

use serde::Deserialize;
use zeroize::Zeroize;

use super::fake::{
    FakeKeys, FakeProtector, FakeReply, FakeServer, RecordingPause, PASSWORD, VAULT_ID,
};

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct BeginBody {
    device_id: String,
    signing_key: String,
    package_key: String,
    message: String,
}

#[derive(Deserialize)]
struct MessageBody {
    message: String,
}
use super::link_tests::{inner, service};
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::SyncFailure;

const ACCEPTED_AT: &str = "2026-01-01T00:00:00Z";
const ACCEPTED_UNIX: u64 = 1_767_225_600;

struct Newcomer {
    device_id: String,
    signing_key: String,
    package_key: String,
    label: String,
}

struct JoinWorld {
    keys: FakeKeys,
    approver: DeviceIdentity,
    vault_key: [u8; 32],
    code: String,
    list: DeviceList,
    entries: Vec<DeviceListEntry>,
    newcomer: Option<Newcomer>,
    answered: Option<Answered>,
    confirmed: bool,
    package: Option<KeyPackageV3>,
    header: Option<Header>,
    ciphertext: Option<String>,
    activated: bool,
    rate_limit_once: bool,
    vault_epoch: u64,
    package_deleted: bool,
    activations: Vec<String>,
    package_fetches: usize,
    activation_mode: ActivationMode,
}

#[derive(Clone, Copy, PartialEq, Eq)]
enum ActivationMode {
    Accept,
    LoseAnswer,
    Refuse,
}

#[derive(Deserialize)]
#[serde(rename_all = "camelCase")]
struct ActivateBody {
    package_digest: String,
}

impl JoinWorld {
    fn new() -> Arc<Mutex<Self>> {
        let keys = FakeKeys::new(9, "official-key");
        let approver = DeviceIdentity::generate().expect("approver");
        let vault_key = [7u8; 32];
        let create = create_entry(
            &approver,
            VAULT_ID,
            &seal_label(
                &vault_key,
                VAULT_ID,
                &approver.device_id,
                "Fictional laptop",
            )
            .expect("label"),
        );
        let list = DeviceList::verify(std::slice::from_ref(&create)).expect("list");
        Arc::new(Mutex::new(Self {
            keys,
            approver,
            vault_key,
            code: pake::generate_code().expect("code"),
            list,
            entries: vec![create],
            newcomer: None,
            answered: None,
            confirmed: false,
            package: None,
            header: None,
            ciphertext: None,
            activated: false,
            rate_limit_once: false,
            vault_epoch: 1,
            package_deleted: false,
            activations: Vec::new(),
            package_fetches: 0,
            activation_mode: ActivationMode::Accept,
        }))
    }

    fn state(&self) -> FakeReply {
        let device_id = self
            .newcomer
            .as_ref()
            .map(|newcomer| newcomer.device_id.clone())
            .unwrap_or_else(|| self.approver.device_id.clone());
        let state = if self.package.is_some() && self.confirmed {
            "approved"
        } else {
            "pairing"
        };
        FakeReply::json(
            200,
            json!({
                "vaultId": VAULT_ID,
                "vaultEpoch": self.vault_epoch,
                "currentRevision": 1,
                "deviceState": state,
                "activatedEpoch": if self.activated { 1 } else { 0 },
                "deviceId": device_id,
            }),
        )
    }

    fn begin(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: BeginBody = request.json();
        let offer = URL_SAFE_NO_PAD.decode(body.message).expect("offer message");
        let approver = ApproverIdentity {
            device_id: self.approver.device_id.clone(),
            signing_key: URL_SAFE_NO_PAD.encode(self.approver.signing_public_key()),
            vault_id: VAULT_ID.to_string(),
            head_digest: self.list.head_digest().to_string(),
        }
        .encode()
        .expect("approver ad");
        let (answered, _new_device_ad) =
            sesame_sync::pake::answer(&self.code, &offer, &approver).expect("answer");
        self.newcomer = Some(Newcomer {
            device_id: body.device_id.to_string(),
            signing_key: body.signing_key.to_string(),
            package_key: body.package_key.to_string(),
            label: "Android phone".to_string(),
        });
        self.answered = Some(answered);
        FakeReply::empty(201)
    }

    fn confirm(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let body: MessageBody = request.json();
        let confirmation = URL_SAFE_NO_PAD.decode(body.message).expect("confirmation");
        let answered = self.answered.take().expect("answered");
        if answered.verify_confirmation(&confirmation).is_err() {
            return FakeReply::empty(400);
        }
        self.confirmed = true;
        self.build_snapshot();
        FakeReply::empty(204)
    }

    fn build_snapshot(&mut self) {
        let newcomer = self.newcomer.as_ref().expect("newcomer");
        let add = add_entry(
            &self.approver,
            &self.list,
            &NewDevice {
                device_id: &newcomer.device_id,
                signing_key: &newcomer.signing_key,
                package_key: &newcomer.package_key,
            },
            &seal_label(
                &self.vault_key,
                VAULT_ID,
                &newcomer.device_id,
                &newcomer.label,
            )
            .expect("label"),
            1,
        )
        .expect("add");
        self.list.extend(&add).expect("extend");
        self.entries.push(add.clone());
        let recipient = URL_SAFE_NO_PAD
            .decode(&newcomer.package_key)
            .expect("package key");
        let sealed = sesame_sync::keys::seal_for_recipient(
            &self.vault_key,
            &recipient,
            VAULT_ID,
            add.epoch_after,
        )
        .expect("package");
        self.package = Some(self.approver.sign_key_package(KeyPackageV3 {
            vault_id: VAULT_ID.to_string(),
            sender_device_id: self.approver.device_id.clone(),
            recipient_device_id: newcomer.device_id.clone(),
            vault_epoch: add.epoch_after,
            entry_digest: add.digest(),
            ciphertext: URL_SAFE_NO_PAD.encode(sealed),
            signature: String::new(),
        }));
        let mut payload = VaultPayload::default();
        payload.vault_name = "Fictional synced vault".to_string();
        payload.vault_id = Some(VAULT_ID.to_string());
        payload.revision = 3;
        let plan = plan_header(&self.approver.device_id, &self.list, None).expect("plan");
        let serialized = serialize_payload(&payload).expect("serialize");
        let blob = encrypt_bytes(&self.vault_key, &serialized, &plan.aad()).expect("encrypt");
        let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("nonce");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&blob.ciphertext)
            .expect("ciphertext");
        let header = build_header(&self.approver, &plan, &nonce, &ciphertext);
        payload.zeroize();
        self.header = Some(header);
        self.ciphertext = Some(blob.ciphertext);
    }

    fn served_header(&self) -> serde_json::Value {
        let header = self.header.as_ref().expect("header");
        let mut value = serde_json::to_value(header).expect("header");
        value["digest"] = json!(header.digest());
        value["receipt"] = json!(self.keys.receipt(header, ACCEPTED_UNIX));
        value["acceptedAt"] = json!(ACCEPTED_AT);
        value
    }

    fn handle(&mut self, request: &super::fake::Recorded) -> FakeReply {
        let endpoint = request.endpoint().split('?').next().unwrap_or_default();
        match (request.method.as_str(), endpoint) {
            ("GET", "/v1/capabilities") => FakeReply::bytes(200, self.keys.capabilities(None)),
            ("POST", "/v1/desktop/link") => super::fake::link_response("Android phone"),
            ("GET", "/v1/sync/state") => self.state(),
            ("POST", "/v1/sync/pairings") => self.begin(request),
            ("GET", "/v1/sync/pairings/mine") => {
                if self.rate_limit_once {
                    self.rate_limit_once = false;
                    let mut reply =
                        FakeReply::json(429, json!({"error":{"code":"too_many_attempts"}}));
                    reply
                        .headers
                        .insert("retry-after".to_string(), "2".to_string());
                    return reply;
                }
                if self.confirmed {
                    FakeReply::json(200, json!({"state": "confirmed"}))
                } else if let Some(answered) = &self.answered {
                    FakeReply::json(
                        200,
                        json!({
                            "state": "answered",
                            "answer": URL_SAFE_NO_PAD.encode(&answered.message),
                        }),
                    )
                } else {
                    FakeReply::json(200, json!({"state": "offered"}))
                }
            }
            ("POST", "/v1/sync/pairings/mine/confirm") => self.confirm(request),
            ("GET", "/v1/sync/key-package") => {
                self.package_fetches += 1;
                match &self.package {
                    Some(_) if self.package_deleted => {
                        FakeReply::json(404, json!({"error":{"code":"sync_not_found"}}))
                    }
                    Some(package) => FakeReply::json(200, json!({"package": package})),
                    None => FakeReply::json(403, json!({"error":{"code":"sync_forbidden"}})),
                }
            }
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
                    .header
                    .as_ref()
                    .filter(|header| header.revision > after)
                    .map(|_| vec![self.served_header()])
                    .unwrap_or_default();
                FakeReply::json(200, json!({"headers": headers}))
            }
            ("GET", "/v1/sync/snapshot") => FakeReply::json(
                200,
                json!({
                    "header": self.header,
                    "acceptedAt": ACCEPTED_AT,
                    "ciphertext": self.ciphertext,
                }),
            ),
            ("POST", "/v1/sync/activate") => {
                let mode = self.activation_mode;
                self.activation_mode = ActivationMode::Accept;
                if mode == ActivationMode::Refuse {
                    return FakeReply::json(503, json!({"error":{"code":"sync_unavailable"}}));
                }
                let body: ActivateBody = request.json();
                self.activations.push(body.package_digest);
                self.activated = true;
                self.package_deleted = true;
                if mode == ActivationMode::LoseAnswer {
                    return FakeReply::json(503, json!({"error":{"code":"sync_unavailable"}}));
                }
                FakeReply::empty(204)
            }
            ("DELETE", _) => FakeReply::empty(204),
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

fn local_session() -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked");
    (session, directory)
}

fn finished_session() -> (Arc<VaultSession>, Vec<u8>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = crate::setup::create_vault(
        path,
        "Fictional phone vault".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    created
        .session
        .complete_recovery_setup(created.recovery_kit.clone())
        .expect("finished");
    (created.session, created.recovery_kit, directory)
}

fn joined_service(
    world: &Arc<Mutex<JoinWorld>>,
) -> (
    Arc<crate::sync::SyncService>,
    Arc<FakeServer>,
    Arc<RecordingPause>,
) {
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(world);
        move |request| world.lock().expect("world").handle(request)
    });
    let pause = RecordingPause::new();
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
        Arc::clone(&pause),
        &keys,
    );
    (service, server, pause)
}

#[test]
fn the_newcomer_joins_with_the_right_code_and_adopts_the_synced_vault() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    let status = service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");
    assert_eq!(status.entry_count, 0);
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional synced vault"
    );
    let state = files::read_connection(inner(&service)).expect("read");
    assert!(state.is_some());
    assert!(world.lock().expect("world").package.is_some());
    let state = sesame_sync::state::read_protected_with(
        &files::state_path(&inner(&service).dir),
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(&service).protector)),
    )
    .expect("state");
    assert!(state.pending_join.is_none());
    assert_eq!(state.activated_epoch, 1);
    let check = crate::sync::key_check::load(inner(&service)).expect("key check");
    assert!(session
        .with_core(|core| Ok(check.describes_vault(&state.vault_id, 1, core.vault_ref()?)))
        .expect("vault"));
    assert!(conflict_copies(&service).is_empty());
    assert_eq!(join_copies(&session).len(), 1);
    assert!(status
        .recovery_kit
        .as_ref()
        .is_some_and(|kit| !kit.is_empty()));
    let requests = server.requests();
    assert!(requests
        .iter()
        .any(|request| { request.endpoint() == "/v1/sync/activate" && request.method == "POST" }));
    assert!(requests.iter().any(|request| {
        request.endpoint().starts_with("/v1/sync/device-list") && request.authorized()
    }));
}

#[test]
fn the_wrong_code_is_refused_and_the_local_vault_is_unchanged() {
    let world = JoinWorld::new();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    let before = session.vault_name().expect("name");
    let result = service.join_with_code(
        Arc::clone(&session),
        "AAAAAAAAAA".to_string(),
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        None,
    );
    assert_eq!(result, Err(SyncFailure::ServerRefused));
    assert_eq!(session.vault_name().expect("name"), before);
    assert!(!files::state_path(&inner(&service).dir).exists());
}

#[test]
fn a_rate_limited_pairing_poll_waits_before_asking_again() {
    let world = JoinWorld::new();
    world.lock().expect("world").rate_limit_once = true;
    let code = world.lock().expect("world").code.clone();
    let (service, server, pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    service
        .join_with_code(
            session,
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined after backoff");
    let sleeps = pause.slept();
    assert!(sleeps
        .iter()
        .any(|duration| *duration >= std::time::Duration::from_secs(3)));
    let polls = server
        .requests()
        .iter()
        .filter(|request| request.endpoint() == "/v1/sync/pairings/mine")
        .count();
    assert!(polls >= 2);
}

impl Clone for FakeKeys {
    fn clone(&self) -> Self {
        Self {
            signing: self.signing.clone(),
            key_id: self.key_id.clone(),
        }
    }
}

#[test]
fn joining_with_the_kit_just_written_down_keeps_that_kit() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, kit, directory) = finished_session();
    let lowercase = String::from_utf8(kit.clone())
        .expect("kit text")
        .to_ascii_lowercase();
    let status = service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            Some(format!("  {lowercase}  ").into_bytes()),
        )
        .expect("joined");
    assert_eq!(status.recovery_kit, None);
    session.lock();
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let reopened = VaultSession::unlock_recovery(path, kit).expect("kit still opens the vault");
    assert_eq!(
        reopened.vault_name().expect("name"),
        "Fictional synced vault"
    );
}

#[test]
fn a_kit_that_does_not_open_this_vault_is_refused_before_pairing() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _kit, _directory) = finished_session();
    let (_other, other_kit, _other_directory) = finished_session();
    let before = server.requests().len();
    for wrong in [other_kit, Vec::new(), vec![0xff, 0xfe], vec![b'A'; 300]] {
        let result = service.join_with_code(
            Arc::clone(&session),
            code.clone(),
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            Some(wrong),
        );
        assert_eq!(result, Err(SyncFailure::InvalidInput));
    }
    assert_eq!(server.requests().len(), before);
    assert_eq!(session.vault_name().expect("name"), "Fictional phone vault");
    assert!(!files::state_path(&inner(&service).dir).exists());
}

#[test]
fn a_kit_from_an_unfinished_setup_is_not_kept() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let directory = crate::test_support::TestDir::new();
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = crate::setup::create_vault(
        path,
        "Fictional phone vault".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    let before = server.requests().len();
    let result = service.join_with_code(
        Arc::clone(&created.session),
        code,
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        Some(created.recovery_kit.clone()),
    );
    assert_eq!(result, Err(SyncFailure::InvalidInput));
    assert_eq!(server.requests().len(), before);
}

fn conflict_copies(service: &Arc<crate::sync::SyncService>) -> Vec<std::path::PathBuf> {
    std::fs::read_dir(sesame_sync::conflict_backup::backup_dir(
        &inner(service).dir,
    ))
    .map(|entries| entries.flatten().map(|entry| entry.path()).collect())
    .unwrap_or_default()
}

fn join_copies(session: &Arc<VaultSession>) -> Vec<crate::backups::SafetyCopy> {
    session
        .safety_copies()
        .expect("safety copies")
        .into_iter()
        .filter(|copy| copy.reason == "join")
        .collect()
}

fn earlier_conflict_copy(service: &Arc<crate::sync::SyncService>, session: &Arc<VaultSession>) {
    let directory = sesame_sync::conflict_backup::backup_dir(&inner(service).dir);
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            let payload = vault
                .open_payload()
                .map_err(|_| crate::error::MobileError::Internal)?;
            let bytes =
                serde_json::to_vec(&*payload).map_err(|_| crate::error::MobileError::Internal)?;
            sesame_sync::conflict_backup::write_verified(
                &directory,
                vault,
                sesame_sync::conflict_backup::Side::ThisDevice,
                4,
                &bytes,
                "1700000000",
            )
            .map_err(|_| crate::error::MobileError::StorageFailed)?;
            Ok(())
        })
        .expect("earlier copy");
}

#[test]
fn joining_with_items_on_the_phone_keeps_a_copy_that_restores_with_the_master_password() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    earlier_conflict_copy(&service, &session);
    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional synced vault"
    );
    let listed = service
        .sync_list_conflict_backups(Arc::clone(&session))
        .expect("conflict backups");
    assert_eq!(listed.len(), 1);
    assert!(!listed[0].readable);
    assert_eq!(listed[0].side, "this-device");
    assert_eq!(listed[0].revision, 4);
    let copies = join_copies(&session);
    assert_eq!(copies.len(), 1);
    let inspection = session
        .inspect_safety_copy(copies[0].name.clone(), PASSWORD.as_bytes().to_vec())
        .expect("the master password opens the copy");
    assert_eq!(inspection.vault_name, "Fictional Vault");
    assert_eq!(
        inspection.login_count as usize,
        crate::test_support::FIXTURE_LOGINS
    );
    assert_eq!(inspection.case, crate::backups::ReplaceCase::DifferentVault);
    session
        .replace_from_backup(
            inspection.token,
            crate::backups::ReplaceCase::DifferentVault,
        )
        .expect("restored");
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let restored = VaultSession::unlock(path, PASSWORD.as_bytes().to_vec()).expect("unlocked");
    assert_eq!(restored.vault_name().expect("name"), "Fictional Vault");
    let logins = restored
        .with_core(|core| Ok(core.open_payload()?.entries.len()))
        .expect("logins");
    assert_eq!(logins, crate::test_support::FIXTURE_LOGINS);
}

#[test]
fn joining_with_an_empty_phone_vault_still_keeps_a_copy() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _kit, _directory) = finished_session();
    assert_eq!(session.backup_status().expect("status").item_count, 0);
    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional synced vault"
    );
    assert_eq!(join_copies(&session).len(), 1);
    assert!(service
        .sync_list_conflict_backups(Arc::clone(&session))
        .expect("conflict backups")
        .is_empty());
}

#[test]
fn the_copy_kept_by_a_join_of_the_same_vault_restores_under_the_joined_key() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_id = Some(VAULT_ID.to_string());
            changed.vault_name = "Fictional phone copy under an older key".to_string();
            core.commit(changed)
        })
        .expect("same vault id");
    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");
    let copies = join_copies(&session);
    assert_eq!(copies.len(), 1);
    let inspection = session
        .inspect_safety_copy(copies[0].name.clone(), PASSWORD.as_bytes().to_vec())
        .expect("the master password opens the copy");
    assert_eq!(
        inspection.vault_name,
        "Fictional phone copy under an older key"
    );
    session
        .replace_from_backup(inspection.token, inspection.case)
        .expect("restored");
    let restored = VaultLoader::load(
        &std::fs::read(directory.path("vault.sesame")).expect("vault"),
        Credential::MasterPassword(PASSWORD),
    )
    .expect("opens with the master password");
    assert_eq!(*restored.key, world.lock().expect("world").vault_key);
    assert_eq!(
        restored.payload.vault_name,
        "Fictional phone copy under an older key"
    );
    let reopened = VaultSession::unlock_with_sync(
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
        Arc::clone(&service),
    )
    .expect("unlocked with Sync");
    assert!(reopened
        .with_core(|core| Ok(crate::sync::transfer::seals_with_current_key(
            inner(&service),
            core.vault_ref()?
        )))
        .expect("checked"));
}

#[test]
fn a_copy_that_cannot_be_written_stops_the_join_and_leaves_the_vault_file_unchanged() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    std::fs::write(directory.path("backups"), b"not a folder").expect("blocked backups");
    let before = std::fs::read(directory.path("vault.sesame")).expect("vault");
    let result = service.join_with_code(
        Arc::clone(&session),
        code,
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        None,
    );
    assert_eq!(result, Err(SyncFailure::StorageFailed));
    assert_eq!(
        std::fs::read(directory.path("vault.sesame")).expect("vault"),
        before
    );
    assert_eq!(session.vault_name().expect("name"), "Fictional Vault");
    assert!(!world.lock().expect("world").activated);
    assert!(conflict_copies(&service).is_empty());
}

fn joined_without_a_kept_kit() -> (
    Arc<crate::sync::SyncService>,
    Arc<VaultSession>,
    crate::sync::SyncJoinStatus,
    crate::test_support::TestDir,
) {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session =
        VaultSession::unlock_with_sync(path, PASSWORD.as_bytes().to_vec(), Arc::clone(&service))
            .expect("unlocked");
    let status = service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");
    (service, session, status, directory)
}

#[test]
fn a_new_kit_from_a_join_stays_until_the_app_confirms_it_was_shown() {
    let (service, session, status, _directory) = joined_without_a_kept_kit();
    let kit = status.recovery_kit.expect("new kit");

    let waiting = service
        .sync_pending_recovery_kit(Arc::clone(&session))
        .expect("pending kit check")
        .expect("kit waits");
    assert_eq!(waiting.recovery_kit, kit);
    assert_eq!(service.unlink(), Err(SyncFailure::KeyChangeUnfinished));
    assert_eq!(
        service.leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec()),
        Err(SyncFailure::KeyChangeUnfinished)
    );

    service
        .sync_acknowledge_recovery_kit(Arc::clone(&session))
        .expect("confirmed");

    assert!(service
        .sync_pending_recovery_kit(Arc::clone(&session))
        .expect("pending kit check")
        .is_none());
    assert!(service.unlink().is_ok());
}

#[test]
fn a_join_retried_after_a_cut_off_attempt_returns_the_kit_that_attempt_kept() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    let kept_by_the_cut_off_attempt = sesame_core::generate_recovery_kit().expect("kit");
    crate::sync::join_kit::remember(
        inner(&service),
        &kept_by_the_cut_off_attempt,
        1,
        &[&*crate::sync::sealing::session_key(&session).expect("key")],
    )
    .expect("kept");

    let status = service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");

    assert_eq!(status.recovery_kit, Some(kept_by_the_cut_off_attempt));
}

#[test]
fn a_join_with_a_kept_kit_leaves_nothing_for_the_app_to_confirm() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, kit, _directory) = finished_session();

    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            Some(kit),
        )
        .expect("joined");

    assert!(crate::sync::join_kit::load(
        inner(&service),
        &crate::sync::sealing::session_key(&session).expect("key")
    )
    .is_none());
    assert!(service
        .sync_pending_recovery_kit(Arc::clone(&session))
        .expect("pending kit check")
        .is_none());
    assert!(service.unlink().is_ok());
}

fn phone_key(session: &Arc<VaultSession>) -> [u8; 32] {
    *crate::sync::sealing::session_key(session).expect("vault key")
}

fn keys_open_with(service: &Arc<crate::sync::SyncService>, key: &[u8; 32]) -> bool {
    DeviceIdentity::load_sealed(
        &files::identity_path(&inner(service).dir),
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(service).protector)),
        key,
    )
    .is_ok()
}

#[test]
fn a_join_seals_the_device_keys_under_the_synced_vault_key_only() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    let before = phone_key(&session);

    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");

    let synced = world.lock().expect("world").vault_key;
    let path = files::identity_path(&inner(&service).dir);
    let body: serde_json::Value =
        serde_json::from_slice(&std::fs::read(&path).expect("keys")).expect("json");
    assert_eq!(body["version"], 3);
    assert!(DeviceIdentity::load_with(
        &path,
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(&service).protector)),
    )
    .is_err());
    assert_eq!(phone_key(&session), synced);
    assert!(keys_open_with(&service, &synced));
    assert!(!keys_open_with(&service, &before));
}

#[test]
fn a_locked_phone_starts_no_join_and_sends_nothing() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();
    session.lock();
    let before = server.requests().len();

    let result = service.join_with_code(
        Arc::clone(&session),
        code,
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        None,
    );

    assert_eq!(result.err(), Some(SyncFailure::Locked));
    assert_eq!(server.requests().len(), before);
    assert!(!files::identity_path(&inner(&service).dir).exists());
}

#[test]
fn a_join_pins_the_device_list_it_verified_in_the_device_keys() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let (service, _server, _pause) = joined_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, _directory) = local_session();

    service
        .join_with_code(
            Arc::clone(&session),
            code,
            "Android phone".to_string(),
            PASSWORD.as_bytes().to_vec(),
            None,
        )
        .expect("joined");

    let state = sesame_sync::state::read_protected_with(
        &files::state_path(&inner(&service).dir),
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(&service).protector)),
    )
    .expect("state");
    let list = state.list().expect("list");
    let identity = DeviceIdentity::load_sealed(
        &files::identity_path(&inner(&service).dir),
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(&service).protector)),
        &phone_key(&session),
    )
    .expect("keys");
    let pinned = identity.pinned_list().expect("pinned list");
    assert_eq!(pinned.vault_id, state.vault_id);
    assert_eq!(pinned.index, list.head());
    assert!(identity.require_pinned(&list).is_ok());
}

struct JoinRun {
    world: Arc<Mutex<JoinWorld>>,
    service: Arc<crate::sync::SyncService>,
    protector: Arc<FakeProtector>,
    session: Arc<VaultSession>,
    directory: crate::test_support::TestDir,
    code: String,
}

fn join_run() -> JoinRun {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let keys = world.lock().expect("world").keys.clone();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        move |request| world.lock().expect("world").handle(request)
    });
    let protector = FakeProtector::new();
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
    JoinRun {
        world,
        service,
        protector,
        session,
        directory,
        code,
    }
}

fn join(run: &JoinRun) -> Result<crate::sync::SyncJoinStatus, SyncFailure> {
    run.service.join_with_code(
        Arc::clone(&run.session),
        run.code.clone(),
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        None,
    )
}

fn hook(name: &'static str, action: impl FnOnce() + 'static) {
    crate::sync::join::JOIN_HOOKS.with(|hooks| hooks.borrow_mut().push((name, Box::new(action))));
}

fn journal_pending(run: &JoinRun) -> bool {
    files::journal_path(&inner(&run.service).dir).exists()
}

fn opens_this_vault(run: &JoinRun, kit: &str) -> bool {
    crate::sync::join::vault_opens_with_kit(&run.session, kit).expect("kit check")
}

fn join_state(run: &JoinRun) -> sesame_sync::state::SyncState {
    sesame_sync::state::read_protected_with(
        &files::state_path(&inner(&run.service).dir),
        &crate::sync::protector::ProtectionAdapter::new(Arc::clone(&inner(&run.service).protector)),
    )
    .expect("state")
}

fn synced_key(run: &JoinRun) -> [u8; 32] {
    run.world.lock().expect("world").vault_key
}

#[test]
fn a_join_writes_the_key_and_the_kit_to_a_sealed_journal_before_it_activates() {
    let run = join_run();
    let seen = Arc::new(Mutex::new(None));
    {
        let seen = Arc::clone(&seen);
        let world = Arc::clone(&run.world);
        let path = files::journal_path(&inner(&run.service).dir);
        hook("journal saved", move || {
            let body: serde_json::Value =
                serde_json::from_slice(&std::fs::read(&path).expect("journal")).expect("json");
            *seen.lock().expect("seen") = Some((
                body["purpose"].as_str().map(str::to_string),
                body["version"].as_u64(),
                world.lock().expect("world").activated,
            ));
        });
    }

    let status = join(&run).expect("joined");

    assert_eq!(
        *seen.lock().expect("seen"),
        Some((Some("join".to_string()), Some(2), false))
    );
    assert!(opens_this_vault(
        &run,
        status.recovery_kit.as_deref().expect("kit")
    ));
    assert!(!journal_pending(&run));
}

#[test]
fn a_join_cut_after_activation_finishes_without_the_key_package_and_with_one_kit() {
    let run = join_run();
    let blocker = run.directory.path("vault.sesame.prev");
    std::fs::create_dir_all(blocker.join("held")).expect("blocking folder");

    let first = join(&run);

    std::fs::remove_dir_all(&blocker).expect("unblocked");
    assert!(first.is_err(), "setup: the vault write fails");
    assert!(run.world.lock().expect("world").package_deleted);
    assert!(journal_pending(&run));
    let fetches = run.world.lock().expect("world").package_fetches;

    let status = join(&run).expect("the retry finishes");

    let world = run.world.lock().expect("world");
    assert_eq!(world.activations.len(), 1);
    assert_eq!(world.package_fetches, fetches);
    drop(world);
    assert_eq!(phone_key(&run.session), synced_key(&run));
    assert!(opens_this_vault(
        &run,
        status.recovery_kit.as_deref().expect("kit")
    ));
    assert!(!journal_pending(&run));
    assert!(join_state(&run).pending_join.is_none());
}

#[test]
fn a_join_whose_activation_answer_was_lost_finishes_from_the_journal() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::LoseAnswer;

    assert!(join(&run).is_err(), "setup: the answer is lost");
    assert!(run.world.lock().expect("world").package_deleted);
    let fetches = run.world.lock().expect("world").package_fetches;

    let status = join(&run).expect("the retry finishes");

    let world = run.world.lock().expect("world");
    assert_eq!(world.activations.len(), 1);
    assert_eq!(world.package_fetches, fetches);
    drop(world);
    assert_eq!(phone_key(&run.session), synced_key(&run));
    assert!(opens_this_vault(
        &run,
        status.recovery_kit.as_deref().expect("kit")
    ));
}

#[test]
fn a_join_cut_before_activation_activates_with_the_digest_the_journal_holds() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;

    assert!(join(&run).is_err(), "setup: the activation is refused");
    assert!(journal_pending(&run));
    assert!(run.world.lock().expect("world").activations.is_empty());

    join(&run).expect("the retry finishes");

    let world = run.world.lock().expect("world");
    let digest = world.package.as_ref().expect("package").digest();
    assert_eq!(world.activations, vec![digest]);
}

#[test]
fn a_join_journal_for_another_vault_is_not_used() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;
    assert!(join(&run).is_err(), "setup: the activation is refused");
    let planted_key = [5u8; 32];
    let (mut package, entries) = {
        let world = run.world.lock().expect("world");
        (
            world.package.clone().expect("package"),
            world.entries.clone(),
        )
    };
    package.vault_id = "vaultFictionalOther01".to_string();
    let kit = sesame_core::generate_recovery_kit().expect("kit");
    let planted = sesame_sync::rekey_journal::Journal::for_join(
        &package,
        &DeviceList::verify(&entries).expect("list"),
        &planted_key,
        crate::sync::join::recovery_for(&planted_key, &kit).expect("recovery"),
        kit,
        1,
    )
    .expect("journal");
    crate::sync::key::save_journal(inner(&run.service), &planted, &phone_key(&run.session))
        .expect("planted");

    join(&run).expect("joined");

    assert_eq!(phone_key(&run.session), synced_key(&run));
    assert!(!journal_pending(&run));
}

#[test]
fn a_join_retried_after_the_vault_was_adopted_keeps_the_edits_made_since() {
    let run = join_run();
    {
        let protector = Arc::clone(&run.protector);
        hook("vault adopted", move || protector.fail_after_protecting(0));
    }
    assert!(join(&run).is_err(), "setup: the state write fails");
    run.protector
        .invalid
        .store(false, std::sync::atomic::Ordering::SeqCst);
    assert_eq!(phone_key(&run.session), synced_key(&run));
    let journal_kit = {
        let journal = sesame_sync::rekey_journal::Journal::load_sealed_with(
            &files::journal_path(&inner(&run.service).dir),
            &crate::sync::protector::ProtectionAdapter::new(Arc::clone(
                &inner(&run.service).protector,
            )),
            &synced_key(&run),
        )
        .expect("journal");
        journal.recovery_kit().expect("kit")
    };
    run.session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional edit after the join".to_string();
            core.commit(changed)
        })
        .expect("edit");

    let status = join(&run).expect("the retry finishes");

    assert_eq!(
        run.session.vault_name().expect("name"),
        "Fictional edit after the join"
    );
    assert_eq!(status.recovery_kit.as_deref(), Some(journal_kit.as_str()));
    assert!(join_state(&run).pending_join.is_none());
    assert!(!journal_pending(&run));
    assert_eq!(run.world.lock().expect("world").activations.len(), 1);
}

#[test]
fn a_join_overtaken_by_a_key_change_says_so_and_can_be_stopped() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;
    let before = phone_key(&run.session);
    assert!(join(&run).is_err(), "setup: the activation is refused");
    run.world.lock().expect("world").vault_epoch = 2;

    assert_eq!(join(&run).err(), Some(SyncFailure::JoinOvertaken));
    assert_eq!(phone_key(&run.session), before);

    assert!(run
        .service
        .leave(
            Arc::clone(&run.session),
            b"fictional-wrong-password".to_vec()
        )
        .is_err());
    assert!(files::state_path(&inner(&run.service).dir).exists());
    assert!(run
        .service
        .leave(Arc::clone(&run.session), PASSWORD.as_bytes().to_vec())
        .expect("stopped joining"));
    let dir = &inner(&run.service).dir;
    assert!(!files::state_path(dir).exists());
    assert!(!files::identity_path(dir).exists());
    assert!(!files::journal_path(dir).exists());
    assert!(files::read_connection(inner(&run.service))
        .expect("read")
        .is_some());
}

#[test]
fn a_kit_replacement_during_a_paused_join_keeps_the_key_so_the_join_still_finishes() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;
    assert!(join(&run).is_err(), "setup: the activation is refused");
    assert!(journal_pending(&run));
    let before = phone_key(&run.session);
    let now = std::time::Instant::now();

    run.session
        .with_core(|core| {
            core.request_recovery_replacement(now, &crate::recovery::BootClock::at(100))?;
            core.complete_recovery_replacement(
                now,
                &crate::recovery::BootClock::at(100 + crate::recovery::MINIMUM_WAIT_SECS),
                PASSWORD.as_bytes(),
            )
        })
        .expect("kit replaced");

    assert_eq!(phone_key(&run.session), before);
    run.world.lock().expect("world").activation_mode = ActivationMode::Accept;
    join(&run).expect("the join finishes");
    assert_eq!(phone_key(&run.session), synced_key(&run));
}

fn serve_a_snapshot_the_old_key_cannot_open(run: &JoinRun) {
    let mut world = run.world.lock().expect("world");
    world.vault_epoch = 2;
    world.ciphertext = Some(URL_SAFE_NO_PAD.encode([3u8; 64]));
}

#[test]
fn a_retried_join_is_named_overtaken_before_it_reads_a_snapshot_under_the_newer_key() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;
    assert!(join(&run).is_err(), "setup: the activation is refused");
    serve_a_snapshot_the_old_key_cannot_open(&run);

    assert_eq!(join(&run).err(), Some(SyncFailure::JoinOvertaken));
}

#[test]
fn a_first_join_is_named_overtaken_before_it_reads_a_snapshot_under_the_newer_key() {
    let run = join_run();
    {
        let world = Arc::clone(&run.world);
        hook("package opened", move || {
            let mut world = world.lock().expect("world");
            world.vault_epoch = 2;
            world.ciphertext = Some(URL_SAFE_NO_PAD.encode([3u8; 64]));
        });
    }

    assert_eq!(join(&run).err(), Some(SyncFailure::JoinOvertaken));
    assert!(!journal_pending(&run));
    assert!(run.world.lock().expect("world").activations.is_empty());
}

#[test]
fn a_join_that_adopted_the_vault_cannot_be_stopped_before_it_shows_its_kit() {
    let run = join_run();
    {
        let protector = Arc::clone(&run.protector);
        hook("vault adopted", move || protector.fail_after_protecting(0));
    }
    assert!(join(&run).is_err(), "setup: the state write fails");
    run.protector
        .invalid
        .store(false, std::sync::atomic::Ordering::SeqCst);
    assert_eq!(phone_key(&run.session), synced_key(&run));

    let stopped = run
        .service
        .leave(Arc::clone(&run.session), PASSWORD.as_bytes().to_vec());

    assert_eq!(stopped.err(), Some(SyncFailure::KeyChangeUnfinished));
    assert!(journal_pending(&run));
    assert!(files::state_path(&inner(&run.service).dir).exists());
    let status = join(&run).expect("the retry finishes");
    assert!(opens_this_vault(
        &run,
        status.recovery_kit.as_deref().expect("kit")
    ));
}

#[test]
fn a_vault_locked_while_the_join_waits_sends_no_pairing_confirmation() {
    let world = JoinWorld::new();
    let code = world.lock().expect("world").code.clone();
    let keys = world.lock().expect("world").keys.clone();
    let (session, _directory) = local_session();
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let session = Arc::clone(&session);
        move |request| {
            if request.endpoint() == "/v1/sync/key-package" {
                session.lock();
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

    let result = service.join_with_code(
        Arc::clone(&session),
        code,
        "Android phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
        None,
    );

    assert_eq!(result.err(), Some(SyncFailure::Locked));
    assert!(!server
        .requests()
        .iter()
        .any(|request| request.endpoint() == "/v1/sync/pairings/mine/confirm"));
}

#[test]
fn a_journal_that_cannot_be_removed_after_the_join_still_returns_the_kit() {
    let run = join_run();
    {
        let path = files::journal_path(&inner(&run.service).dir);
        hook("join finished", move || {
            std::fs::remove_file(&path).expect("journal removed");
            std::fs::create_dir_all(path.join("held")).expect("journal path blocked");
        });
    }

    let status = join(&run).expect("joined");

    assert!(opens_this_vault(
        &run,
        status.recovery_kit.as_deref().expect("kit")
    ));
    let _ = std::fs::remove_dir_all(files::journal_path(&inner(&run.service).dir));
}

#[test]
fn a_join_journal_left_after_a_finished_join_is_forgotten_at_the_next_unlock() {
    let run = join_run();
    join(&run).expect("joined");
    let key = synced_key(&run);
    let (package, entries) = {
        let world = run.world.lock().expect("world");
        (
            world.package.clone().expect("package"),
            world.entries.clone(),
        )
    };
    let kit = sesame_core::generate_recovery_kit().expect("kit");
    let leftover = sesame_sync::rekey_journal::Journal::for_join(
        &package,
        &DeviceList::verify(&entries).expect("list"),
        &key,
        crate::sync::join::recovery_for(&key, &kit).expect("recovery"),
        kit,
        1,
    )
    .expect("journal");
    crate::sync::key::save_journal(inner(&run.service), &leftover, &key).expect("leftover");
    run.session.lock();

    VaultSession::unlock_with_sync(
        run.directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
        Arc::clone(&run.service),
    )
    .expect("unlocked with Sync");

    assert!(!journal_pending(&run));
}

fn raise_the_epoch_in_the_list_only(world: &mut JoinWorld) {
    let third = DeviceIdentity::generate().expect("third");
    let add = add_entry(
        &world.approver,
        &world.list,
        &NewDevice {
            device_id: &third.device_id,
            signing_key: &URL_SAFE_NO_PAD.encode(third.signing_public_key()),
            package_key: &URL_SAFE_NO_PAD.encode(third.package_public_key()),
        },
        &seal_label(
            &world.vault_key,
            VAULT_ID,
            &third.device_id,
            "Fictional tablet",
        )
        .expect("label"),
        1,
    )
    .expect("add");
    world.list.extend(&add).expect("extend");
    world.entries.push(add);
    let removal = sesame_sync::engine::remove_entry(&world.approver, &world.list, &third.device_id)
        .expect("removal");
    world.list.extend(&removal).expect("extend");
    world.entries.push(removal);
    assert_eq!(world.list.epoch(), 2);
    assert_eq!(world.vault_epoch, 1);
}

#[test]
fn a_join_whose_key_is_older_than_the_verified_list_adopts_nothing_while_the_server_says_otherwise()
{
    let run = join_run();
    {
        let world = Arc::clone(&run.world);
        hook("package opened", move || {
            raise_the_epoch_in_the_list_only(&mut world.lock().expect("world"));
        });
    }
    let before = phone_key(&run.session);

    assert_eq!(join(&run).err(), Some(SyncFailure::JoinOvertaken));
    assert_eq!(phone_key(&run.session), before);
    assert!(!journal_pending(&run));
    assert!(run.world.lock().expect("world").activations.is_empty());
    assert_eq!(join_state(&run).activated_epoch, 0);
}

#[test]
fn a_retried_join_whose_key_is_older_than_the_verified_list_adopts_nothing() {
    let run = join_run();
    run.world.lock().expect("world").activation_mode = ActivationMode::Refuse;
    assert!(join(&run).is_err(), "setup: the activation is refused");
    assert!(journal_pending(&run));
    let before = phone_key(&run.session);
    raise_the_epoch_in_the_list_only(&mut run.world.lock().expect("world"));

    assert_eq!(join(&run).err(), Some(SyncFailure::JoinOvertaken));
    assert_eq!(phone_key(&run.session), before);
    assert_eq!(run.world.lock().expect("world").activations.len(), 0);
    assert_eq!(join_state(&run).activated_epoch, 0);
}
