use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::api;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::VaultLoader;
use sesame_core::storage::{
    commit_payload_change, complete_recovery_setup_for_session, write_vault_file,
};
use sesame_core::types::{CipherBlob, VaultEntry, VaultPayload};
use sesame_core::{fill_secret, unix_timestamp, UnlockedVault};
use sesame_mobile::{
    create_vault, DraftSecret, E2eConnection, ItemDraft, ItemKind, SyncConflictChoice,
    SyncDeviceProtector, SyncHttpRequest, SyncHttpResponse, SyncOutcome, SyncProtectionError,
    SyncService, SyncTransport, SyncTransportError, VaultSession,
};
use sesame_sync::devicelist::{DeviceList, DeviceListEntry};
use sesame_sync::engine::{
    add_entry, build_header, create_entry, plan_header, remove_entry, seal_label, verify_accepted,
    verify_server_view, NewDevice, ServedHeader, ServerView, VerifiedUpdate,
};
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::keys::seal_for_recipient;
use sesame_sync::pairing::{package_key_commitment, ApproverIdentity, NewDeviceIdentity};
use sesame_sync::pake::{self, Offer};
use sesame_sync::request::KeyPackageV3;
use sesame_sync::state::{payload_digest, SyncState};
use sesame_sync::wire::{
    encode, headers_path, pairing_answer_path, parse, Accepted, ApproveBody, BeginPairingBody,
    CreateVaultBody, DevicesView, Entries, Headers, MessageBody, PackageBody, PairingRecord,
    PairingStatus, RemoveBody, ServedSnapshot, StateView, UploadBody, PATH_DEVICES,
    PATH_DEVICES_REMOVE, PATH_DEVICE_LIST, PATH_KEY_PACKAGE, PATH_PAIRINGS, PATH_PAIRING_CONFIRM,
    PATH_PAIRING_MINE, PATH_SNAPSHOT, PATH_SNAPSHOTS, PATH_STATE,
};

const PASSWORD: &str = "fictional-otter-meadow-42";
const VAULT_NAME: &str = "Fictional Home";
const LOGIN_ID: &str = "login-harbor-mail";
const LOGIN_TITLE: &str = "Harbor Mail";
const ANDROID_EDIT: &str = "Harbor Mail (edited on Android)";
const DESKTOP_EDIT: &str = "Harbor Mail (edited on desktop)";
const ANDROID_SECOND_EDIT: &str = "Harbor Mail (edited twice on Android)";
const DESKTOP_SECOND_EDIT: &str = "Harbor Mail (edited twice on desktop)";
const TOKEN_A: &str = "fictional-desktop-token";
const TOKEN_B: &str = "fictional-android-token";
const TOKEN_C: &str = "fictional-tablet-token";
const TOKEN_D: &str = "fictional-laptop-token";

fn split_origin(url: &str) -> (String, String) {
    let rest = url
        .strip_prefix("http://")
        .expect("the harness speaks plain loopback http");
    let (authority, target) = match rest.find('/') {
        Some(index) => (&rest[..index], &rest[index..]),
        None => (rest, "/"),
    };
    let host = authority
        .rsplit_once(':')
        .map_or(authority, |(host, _)| host);
    assert!(
        host == "127.0.0.1" || host.eq_ignore_ascii_case("localhost") || host == "[::1]",
        "the e2e harness only reaches loopback, got {authority}"
    );
    (authority.to_string(), target.to_string())
}

fn http_request(
    url: &str,
    method: &str,
    headers: &[(String, String)],
    body: Option<&[u8]>,
) -> (u16, HashMap<String, String>, Vec<u8>) {
    let (authority, target) = split_origin(url);
    let mut stream = TcpStream::connect(&authority).expect("connect to the e2e server");
    stream
        .set_read_timeout(Some(Duration::from_secs(60)))
        .expect("read timeout");
    stream
        .set_write_timeout(Some(Duration::from_secs(60)))
        .expect("write timeout");
    let mut request =
        format!("{method} {target} HTTP/1.1\r\nHost: {authority}\r\nConnection: close\r\n");
    for (name, value) in headers {
        assert!(
            !value.contains(['\r', '\n']),
            "a header value tried to split the request"
        );
        request.push_str(&format!("{name}: {value}\r\n"));
    }
    if let Some(bytes) = body {
        request.push_str(&format!("Content-Length: {}\r\n", bytes.len()));
    }
    request.push_str("\r\n");
    stream
        .write_all(request.as_bytes())
        .expect("write the request head");
    if let Some(bytes) = body {
        stream.write_all(bytes).expect("write the request body");
    }
    stream.flush().expect("flush the request");
    let mut raw = Vec::new();
    stream.read_to_end(&mut raw).expect("read the response");
    parse_http_response(&raw)
}

fn parse_http_response(raw: &[u8]) -> (u16, HashMap<String, String>, Vec<u8>) {
    let split = raw
        .windows(4)
        .position(|window| window == b"\r\n\r\n")
        .expect("the response has a header terminator");
    let head = std::str::from_utf8(&raw[..split]).expect("the response head is text");
    let mut lines = head.split("\r\n");
    let status_line = lines.next().expect("a status line");
    let status: u16 = status_line
        .split(' ')
        .nth(1)
        .expect("a status code")
        .parse()
        .expect("a numeric status code");
    let mut headers = HashMap::new();
    for line in lines {
        let (name, value) = line.split_once(':').expect("a header line");
        headers.insert(name.trim().to_ascii_lowercase(), value.trim().to_string());
    }
    let mut body = raw[split + 4..].to_vec();
    if headers
        .get("transfer-encoding")
        .is_some_and(|value| value.to_ascii_lowercase().contains("chunked"))
    {
        body = decode_chunked(&body);
    } else if let Some(length) = headers
        .get("content-length")
        .and_then(|value| value.parse::<usize>().ok())
    {
        body.truncate(length);
    }
    (status, headers, body)
}

fn decode_chunked(raw: &[u8]) -> Vec<u8> {
    let mut rest = raw;
    let mut out = Vec::new();
    loop {
        let end = rest
            .windows(2)
            .position(|window| window == b"\r\n")
            .expect("a chunk size line");
        let size_text = std::str::from_utf8(&rest[..end]).expect("a chunk size");
        let size =
            usize::from_str_radix(size_text.split(';').next().unwrap_or(size_text).trim(), 16)
                .expect("a hexadecimal chunk size");
        rest = &rest[end + 2..];
        if size == 0 {
            break;
        }
        out.extend_from_slice(&rest[..size]);
        rest = &rest[size + 2..];
    }
    out
}

struct LoopbackTransport {
    origin: String,
}

impl SyncTransport for LoopbackTransport {
    fn execute(&self, request: SyncHttpRequest) -> Result<SyncHttpResponse, SyncTransportError> {
        if !request.url.starts_with(&format!("{}/", self.origin)) || request.max_response_bytes < 0
        {
            return Err(SyncTransportError::InvalidRequest);
        }
        let headers = request
            .headers
            .iter()
            .map(|header| (header.name.clone(), header.value.clone()))
            .collect::<Vec<_>>();
        let (status, headers, body) = http_request(
            &request.url,
            &request.method,
            &headers,
            request.body.as_deref(),
        );
        if body.len() as i64 > request.max_response_bytes {
            return Err(SyncTransportError::TooLarge);
        }
        Ok(SyncHttpResponse {
            status: i32::from(status),
            headers,
            body,
        })
    }
}

#[derive(Default)]
struct MemoryProtector {
    key: std::sync::atomic::AtomicBool,
}

impl MemoryProtector {
    fn key(&self) -> Result<(), SyncProtectionError> {
        if self.key.load(std::sync::atomic::Ordering::SeqCst) {
            Ok(())
        } else {
            Err(SyncProtectionError::KeyInvalidated)
        }
    }
}

impl SyncDeviceProtector for MemoryProtector {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        self.key()?;
        let mut out = vec![0x5a];
        out.extend_from_slice(&plaintext);
        Ok(out)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        self.key()?;
        match blob.split_first() {
            Some((0x5a, rest)) => Ok(rest.to_vec()),
            Some(_) => Err(SyncProtectionError::UnsupportedVersion),
            None => Err(SyncProtectionError::Malformed),
        }
    }

    fn ensure_available(&self) -> Result<(), SyncProtectionError> {
        self.key()
    }

    fn create_key(&self) -> Result<(), SyncProtectionError> {
        self.key.store(true, std::sync::atomic::Ordering::SeqCst);
        Ok(())
    }

    fn delete_key(&self) -> Result<bool, SyncProtectionError> {
        self.key.store(false, std::sync::atomic::Ordering::SeqCst);
        Ok(true)
    }
}

struct DesktopClient {
    origin: String,
    token: String,
    instance_key: String,
}

impl DesktopClient {
    fn request(
        &self,
        method: &str,
        path: &str,
        body: Option<&[u8]>,
        signature: Option<String>,
    ) -> Vec<u8> {
        let mut headers = vec![(
            "Authorization".to_string(),
            format!("Sesame {}", self.token),
        )];
        if let Some(signature) = signature {
            headers.push(("Sesame-Request-Signature".to_string(), signature));
        }
        if body.is_some() {
            headers.push(("Content-Type".to_string(), "application/json".to_string()));
        }
        let (status, _headers, response) =
            http_request(&format!("{}{}", self.origin, path), method, &headers, body);
        assert!(
            (200..=299).contains(&status),
            "{method} {path} answered {status}: {}",
            String::from_utf8_lossy(&response)
        );
        response
    }

    fn get(&self, path: &str) -> Vec<u8> {
        self.request("GET", path, None, None)
    }

    fn signed(
        &self,
        identity: &DeviceIdentity,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
    ) -> Vec<u8> {
        let raw = body.clone().unwrap_or_default();
        let mut nonce = [0u8; sesame_sync::canonical::REQUEST_NONCE_BYTES];
        fill_secret(&mut nonce).expect("request nonce");
        let nonce = URL_SAFE_NO_PAD.encode(nonce);
        let timestamp = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("clock")
            .as_secs();
        let signature = sesame_sync::wire::request_signature_header(
            identity,
            method,
            path,
            &raw,
            &self.token,
            timestamp,
            &nonce,
        );
        self.request(method, path, body.as_deref(), Some(signature))
    }

    fn create_vault(&self, identity: &DeviceIdentity, entry: &DeviceListEntry) {
        let body = encode(&CreateVaultBody { entry }).expect("create body");
        self.signed(identity, "POST", "/v1/sync/vault", Some(body));
    }

    fn state(&self) -> StateView {
        parse(&self.get(PATH_STATE)).expect("state")
    }

    fn entries(&self, after: u64) -> Vec<DeviceListEntry> {
        let body: Entries =
            parse(&self.get(&format!("{PATH_DEVICE_LIST}?after={after}"))).expect("device list");
        body.entries
    }

    fn headers(&self, after: u64) -> Vec<ServedHeader> {
        let body: Headers = parse(&self.get(&headers_path(after))).expect("headers");
        body.headers
    }

    fn snapshot(&self) -> ServedSnapshot {
        parse(&self.get(PATH_SNAPSHOT)).expect("snapshot")
    }

    fn devices(&self) -> DevicesView {
        parse(&self.get(PATH_DEVICES)).expect("devices")
    }

    fn pairing_status(&self) -> PairingStatus {
        parse(&self.get(PATH_PAIRING_MINE)).expect("pairing status")
    }

    fn begin_pairing(
        &self,
        identity: &DeviceIdentity,
        signing_key: &str,
        package_key: &str,
        message: &[u8],
    ) {
        let message = URL_SAFE_NO_PAD.encode(message);
        let body = encode(&BeginPairingBody {
            device_id: &identity.device_id,
            signing_key,
            package_key,
            message: &message,
        })
        .expect("begin pairing body");
        self.signed(identity, "POST", PATH_PAIRINGS, Some(body));
    }

    fn answer_pairing(&self, identity: &DeviceIdentity, device_id: &str, message: &[u8]) {
        let message = URL_SAFE_NO_PAD.encode(message);
        let body = encode(&MessageBody { message: &message }).expect("answer body");
        self.signed(
            identity,
            "POST",
            &pairing_answer_path(device_id),
            Some(body),
        );
    }

    fn confirm_pairing(&self, identity: &DeviceIdentity, message: &[u8]) {
        let message = URL_SAFE_NO_PAD.encode(message);
        let body = encode(&MessageBody { message: &message }).expect("confirm body");
        self.signed(identity, "POST", PATH_PAIRING_CONFIRM, Some(body));
    }

    fn approve(&self, identity: &DeviceIdentity, entry: &DeviceListEntry, package: &KeyPackageV3) {
        let body = encode(&ApproveBody { entry, package }).expect("approve body");
        self.signed(identity, "POST", PATH_DEVICES, Some(body));
    }

    fn remove(
        &self,
        identity: &DeviceIdentity,
        entry: &DeviceListEntry,
        packages: &[KeyPackageV3],
    ) {
        let body = encode(&RemoveBody { entry, packages }).expect("remove body");
        self.signed(identity, "POST", PATH_DEVICES_REMOVE, Some(body));
    }
}

struct Desktop {
    identity: DeviceIdentity,
    client: DesktopClient,
    vault: UnlockedVault,
    state: SyncState,
}

impl Desktop {
    fn refresh(&self) -> (StateView, VerifiedUpdate) {
        let server = self.client.state();
        let entries_after = self
            .client
            .entries(u64::try_from(self.state.entries.len()).expect("entry count"));
        let headers = if server.current_revision == 0 {
            Vec::new()
        } else {
            self.client
                .headers(self.state.head_revision().saturating_sub(1))
        };
        let update = verify_server_view(
            &self.state,
            &self.client.instance_key,
            &ServerView {
                entries_after: &entries_after,
                headers: &headers,
                latest_revision: server.current_revision,
            },
        )
        .expect("the desktop verifies the server view");
        (server, update)
    }

    fn local_payload(&self) -> VaultPayload {
        (*self.vault.open_payload().expect("the desktop payload")).clone()
    }

    fn local_digest(&self) -> String {
        let bytes = serde_json::to_vec(&self.local_payload()).expect("payload json");
        payload_digest(&bytes)
    }

    fn item_title(&self) -> String {
        self.local_payload()
            .entries
            .iter()
            .find(|entry| entry.id == LOGIN_ID)
            .expect("the desktop login")
            .title
            .clone()
    }

    fn set_item_title(&mut self, title: &str) {
        let mut payload = self.local_payload();
        let item = payload
            .entries
            .iter_mut()
            .find(|entry| entry.id == LOGIN_ID)
            .expect("the desktop login");
        item.title = title.to_string();
        item.updated_at = unix_timestamp();
        commit_payload_change(&mut self.vault, payload).expect("the desktop edit");
    }

    fn pull(&mut self) -> u64 {
        let (server, update) = self.refresh();
        if server.current_revision > self.state.head_revision() {
            let head = update.head.clone().expect("a synced vault has a head");
            let snapshot = self.client.snapshot();
            assert_eq!(
                snapshot.header.digest(),
                head.digest(),
                "the snapshot is the head the history names"
            );
            let ciphertext = URL_SAFE_NO_PAD
                .decode(&snapshot.ciphertext)
                .expect("snapshot ciphertext");
            head.verify_ciphertext(&ciphertext)
                .expect("the snapshot ciphertext matches its header");
            let blob = CipherBlob {
                nonce: head.nonce.clone(),
                ciphertext: snapshot.ciphertext.clone(),
            };
            let key = self
                .vault
                .expose_vault_key(|key| Ok(*key))
                .expect("the desktop vault key");
            let opened = VaultLoader::open_snapshot(head.version, &key, &blob, &head.aad())
                .expect("the desktop opens the synced snapshot");
            let payload = (*opened.payload()).clone();
            commit_payload_change(&mut self.vault, payload).expect("the desktop applies the pull");
        }
        self.state.entries = update.entries;
        self.state.head = update.head;
        self.state.receipt = update.receipt;
        self.state.payload_digest = self.local_digest();
        server.current_revision
    }

    fn push(&mut self) -> u64 {
        let (server, update) = self.refresh();
        assert_eq!(
            server.current_revision,
            self.state.head_revision(),
            "the desktop uploads only from its own head"
        );
        let plan = plan_header(
            &self.identity.device_id,
            &update.list,
            self.state.head.as_ref(),
        )
        .expect("the desktop plans a header");
        let payload = self.local_payload();
        let bytes = serde_json::to_vec(&payload).expect("payload json");
        let digest = payload_digest(&bytes);
        let padded = serialize_payload(&payload).expect("the padded payload");
        let blob = self
            .vault
            .expose_vault_key(|key| encrypt_bytes(key, &padded, &plan.aad()))
            .expect("the desktop encrypts the snapshot");
        let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("snapshot nonce");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&blob.ciphertext)
            .expect("snapshot ciphertext");
        let header = build_header(&self.identity, &plan, &nonce, &ciphertext);
        let encoded = URL_SAFE_NO_PAD.encode(&ciphertext);
        let body = encode(&UploadBody {
            header: &header,
            ciphertext: &encoded,
        })
        .expect("upload body");
        let raw = self
            .client
            .signed(&self.identity, "POST", PATH_SNAPSHOTS, Some(body));
        let accepted: Accepted = parse(&raw).expect("accepted");
        let receipt = verify_accepted(
            &header,
            &accepted.digest,
            accepted.revision,
            &accepted.receipt,
            &accepted.accepted_at,
            &self.client.instance_key,
        )
        .expect("the desktop verifies the receipt");
        let revision = header.revision;
        self.state.entries = update.entries;
        self.state.head = Some(header);
        self.state.payload_digest = digest;
        self.state.receipt = Some(receipt);
        revision
    }

    fn wait_for_offered(&self) -> PairingRecord {
        let deadline = Instant::now() + Duration::from_secs(60);
        loop {
            let view = self.client.devices();
            if let Some(offered) = view
                .pairings
                .into_iter()
                .find(|pairing| pairing.state == "offered")
            {
                return offered;
            }
            assert!(Instant::now() < deadline, "no offered pairing appeared");
            std::thread::sleep(Duration::from_millis(100));
        }
    }

    fn answer(&self, offered: &PairingRecord, code: &str) -> (pake::Answered, NewDeviceIdentity) {
        let received = URL_SAFE_NO_PAD
            .decode(&offered.offer)
            .expect("pairing offer");
        let approver = ApproverIdentity {
            device_id: self.identity.device_id.clone(),
            signing_key: URL_SAFE_NO_PAD.encode(self.identity.signing_public_key()),
            vault_id: self.state.vault_id.clone(),
            head_digest: DeviceList::verify(&self.state.entries)
                .expect("the desktop device list")
                .head_digest()
                .to_string(),
        }
        .encode()
        .expect("approver advertisement");
        let (answered, seen) = pake::answer(code, &received, &approver).expect("the codes match");
        let newcomer = NewDeviceIdentity::decode(&seen).expect("newcomer advertisement");
        assert_eq!(newcomer.device_id, offered.device_id);
        assert_eq!(newcomer.signing_key, offered.signing_key);
        assert_eq!(
            newcomer.package_key,
            package_key_commitment(&offered.package_key)
        );
        self.client
            .answer_pairing(&self.identity, &offered.device_id, &answered.message);
        (answered, newcomer)
    }

    fn wait_for_confirmation(&self, device_id: &str) -> String {
        let deadline = Instant::now() + Duration::from_secs(60);
        loop {
            let view = self.client.devices();
            if let Some(confirm) = view
                .pairings
                .into_iter()
                .find(|pairing| pairing.device_id == device_id)
                .and_then(|pairing| pairing.confirm)
            {
                return confirm;
            }
            assert!(Instant::now() < deadline, "the new device did not confirm");
            std::thread::sleep(Duration::from_millis(100));
        }
    }

    fn approve_newcomer(
        &mut self,
        offered: &PairingRecord,
        newcomer: &NewDeviceIdentity,
        confirmed: &str,
        answered: pake::Answered,
        floor: u64,
    ) -> KeyPackageV3 {
        answered
            .verify_confirmation(
                &URL_SAFE_NO_PAD
                    .decode(confirmed)
                    .expect("pairing confirmation"),
            )
            .expect("the new device proved the code");
        let list = DeviceList::verify(&self.state.entries).expect("the desktop device list");
        let sealed = self
            .vault
            .expose_vault_key(|key| {
                Ok(seal_label(
                    key,
                    &self.state.vault_id,
                    &offered.device_id,
                    &newcomer.label,
                )?)
            })
            .expect("the newcomer label");
        let entry = add_entry(
            &self.identity,
            &list,
            &NewDevice {
                device_id: &offered.device_id,
                signing_key: &offered.signing_key,
                package_key: &offered.package_key,
            },
            &sealed,
            floor,
        )
        .expect("the desktop adds the newcomer");
        let recipient = URL_SAFE_NO_PAD
            .decode(&offered.package_key)
            .expect("newcomer package key");
        let sealed_key = self
            .vault
            .expose_vault_key(|key| {
                seal_for_recipient(key, &recipient, &self.state.vault_id, list.epoch())
            })
            .expect("the newcomer key package");
        let package = self.identity.sign_key_package(KeyPackageV3 {
            vault_id: self.state.vault_id.clone(),
            sender_device_id: self.identity.device_id.clone(),
            recipient_device_id: offered.device_id.clone(),
            vault_epoch: list.epoch(),
            entry_digest: entry.digest(),
            ciphertext: URL_SAFE_NO_PAD.encode(sealed_key),
            signature: String::new(),
        });
        self.client.approve(&self.identity, &entry, &package);
        self.state.entries.push(entry);
        package
    }

    fn admit(
        &mut self,
        code: &str,
        floor: u64,
    ) -> (PairingRecord, NewDeviceIdentity, KeyPackageV3) {
        let offered = self.wait_for_offered();
        let (answered, newcomer) = self.answer(&offered, code);
        let confirmed = self.wait_for_confirmation(&offered.device_id);
        let package = self.approve_newcomer(&offered, &newcomer, &confirmed, answered, floor);
        (offered, newcomer, package)
    }
}

fn login_entry() -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = LOGIN_ID.to_string();
    entry.title = LOGIN_TITLE.to_string();
    entry.url = "https://mail.example.test".to_string();
    entry.urls = vec!["https://mail.example.test".to_string()];
    entry.username = "river".to_string();
    entry.password = "fictional-login-secret".to_string();
    entry.notes = Some("a fictional note".to_string());
    entry.created_at = 1_800_000_000;
    entry.updated_at = 1_800_000_000;
    entry.password_updated_at = 1_800_000_000;
    entry.revision = 1;
    entry
}

fn create_desktop_vault(vault_path: &Path) -> (UnlockedVault, String) {
    let (opened, recovery_kit) =
        api::create_vault(PASSWORD, VAULT_NAME).expect("the desktop creates a vault");
    write_vault_file(vault_path, &opened.file).expect("the desktop writes the vault");
    let mut vault = UnlockedVault::from_opened(vault_path.to_path_buf(), &opened)
        .expect("the desktop opens its own vault");
    complete_recovery_setup_for_session(&mut vault, &recovery_kit)
        .expect("the desktop completes recovery setup");
    let mut payload = (*vault.open_payload().expect("the desktop payload")).clone();
    payload.entries.push(login_entry());
    commit_payload_change(&mut vault, payload).expect("the desktop adds its login");
    let vault_id = vault
        .open_payload()
        .expect("the desktop payload")
        .vault_id
        .clone()
        .expect("a fresh vault has an id");
    (vault, vault_id)
}

fn android_edit(session: &Arc<VaultSession>, title: &str) {
    let detail = session
        .item_detail(LOGIN_ID.to_string())
        .expect("the Android detail");
    let draft = ItemDraft {
        id: Some(LOGIN_ID.to_string()),
        kind: ItemKind::Login,
        expected_revision: Some(detail.revision),
        title: title.to_string(),
        folder_id: None,
        tags: Vec::new(),
        fields: Vec::new(),
        secrets: vec![DraftSecret {
            key: "password".to_string(),
            value: Some(b"fictional-android-secret".to_vec()),
        }],
        totp: None,
    };
    session.save_item(draft).expect("the Android edit");
}

fn android_title(session: &Arc<VaultSession>) -> String {
    session
        .item_detail(LOGIN_ID.to_string())
        .expect("the Android detail")
        .title
}

fn desktop_core_title(path: &Path) -> String {
    let file = VaultLoader::read(path).expect("the desktop loader reads the Android file");
    let opened =
        api::open_vault_with_password(&file, PASSWORD).expect("the desktop core opens the vault");
    let title = opened
        .payload
        .entries
        .iter()
        .find(|entry| entry.id == LOGIN_ID)
        .expect("the edited login")
        .title
        .clone();
    title
}

fn android_session_title(path: &Path) -> String {
    let session = VaultSession::unlock(
        path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("the Android session opens the desktop file");
    let title = android_title(&session);
    session.lock();
    title
}

fn fresh_dir(path: &Path) {
    let _ = std::fs::remove_dir_all(path);
    std::fs::create_dir_all(path).expect("a fresh work directory");
}

fn begin_newcomer(
    identity: &DeviceIdentity,
    client: &DesktopClient,
    code: &str,
    label: &str,
) -> Offer {
    let advertisement = NewDeviceIdentity {
        device_id: identity.device_id.clone(),
        signing_key: URL_SAFE_NO_PAD.encode(identity.signing_public_key()),
        package_key: package_key_commitment(&URL_SAFE_NO_PAD.encode(identity.package_public_key())),
        label: label.to_string(),
    }
    .encode()
    .expect("the newcomer advertisement");
    let offer = Offer::begin(code, &advertisement).expect("the pairing offer");
    client.begin_pairing(
        identity,
        &URL_SAFE_NO_PAD.encode(identity.signing_public_key()),
        &URL_SAFE_NO_PAD.encode(identity.package_public_key()),
        &offer.message,
    );
    offer
}

fn finish_newcomer(offer: Offer, identity: &DeviceIdentity, client: &DesktopClient) -> Vec<u8> {
    let deadline = Instant::now() + Duration::from_secs(60);
    let answer = loop {
        let status = client.pairing_status();
        if status.state == "answered" {
            break status.answer.expect("the answer");
        }
        assert!(Instant::now() < deadline, "the desktop did not answer");
        std::thread::sleep(Duration::from_millis(100));
    };
    let completed = offer
        .finish(&URL_SAFE_NO_PAD.decode(answer).expect("answer bytes"))
        .expect("the pairing codes match");
    client.confirm_pairing(identity, &completed.confirmation);
    completed.confirmation
}

#[test]
#[ignore = "needs the Go test server named by SESAME_SYNC_E2E_URL and SESAME_SYNC_E2E_KEY"]
fn the_android_sync_client_round_trips_with_the_desktop_against_the_real_service() {
    let origin = std::env::var("SESAME_SYNC_E2E_URL").expect("the server URL");
    let instance_key = std::env::var("SESAME_SYNC_E2E_KEY").expect("the instance key");
    let work =
        PathBuf::from(std::env::var("SESAME_SYNC_E2E_WORK").expect("the scratch work directory"));
    std::fs::create_dir_all(&work).expect("the scratch work directory");
    let desktop_dir = work.join("desktop");
    let phone_dir = work.join("phone");
    let tablet_dir = work.join("tablet");
    for dir in [&desktop_dir, &phone_dir, &tablet_dir] {
        fresh_dir(dir);
    }
    let desktop_vault_path = desktop_dir.join("vault.sesame");
    let desktop_original_path = work.join("desktop-original.sesame");
    let phone_vault_path = phone_dir.join("vault.sesame");
    let phone_sync_dir = phone_dir.join("sync");

    let (desktop_vault, vault_id) = create_desktop_vault(&desktop_vault_path);
    let desktop_identity = DeviceIdentity::generate().expect("the desktop identity");
    let desktop_client = DesktopClient {
        origin: origin.clone(),
        token: TOKEN_A.to_string(),
        instance_key: instance_key.clone(),
    };
    let sealed = desktop_vault
        .expose_vault_key(|key| {
            Ok(seal_label(
                key,
                &vault_id,
                &desktop_identity.device_id,
                "Desktop A",
            )?)
        })
        .expect("the desktop label");
    let create = create_entry(&desktop_identity, &vault_id, &sealed);
    DeviceList::verify(std::slice::from_ref(&create)).expect("the create entry");
    desktop_client.create_vault(&desktop_identity, &create);
    let mut desktop = Desktop {
        state: SyncState::new(&vault_id, &desktop_identity.device_id),
        identity: desktop_identity,
        client: desktop_client,
        vault: desktop_vault,
    };
    desktop.state.entries = vec![create];
    desktop.state.activated_epoch = 1;
    assert_eq!(desktop.push(), 1, "the desktop uploads the first snapshot");
    assert_eq!(desktop.item_title(), LOGIN_TITLE);
    std::fs::copy(&desktop_vault_path, &desktop_original_path).expect("the original copy");

    let phone_vault = create_vault(
        phone_vault_path.to_string_lossy().into_owned(),
        "Fictional Phone".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("the Android vault");
    phone_vault
        .session
        .complete_recovery_setup(phone_vault.recovery_kit.clone())
        .expect("the Android vault finishes recovery setup");
    let phone_session = Arc::clone(&phone_vault.session);
    let protector: Arc<dyn SyncDeviceProtector> = Arc::new(MemoryProtector::default());
    let transport: Arc<dyn SyncTransport> = Arc::new(LoopbackTransport {
        origin: origin.clone(),
    });
    let phone_service = SyncService::new_for_e2e(
        phone_sync_dir.to_string_lossy().into_owned(),
        "0.1.0".to_string(),
        E2eConnection {
            origin: origin.clone(),
            token: TOKEN_B.to_string(),
            instance_key: instance_key.clone(),
            device_id: "fictional-phone".to_string(),
            device_name: "Fictional Phone".to_string(),
        },
        Arc::clone(&transport),
        Arc::clone(&protector),
    )
    .expect("the e2e Android service");

    let code = pake::generate_code().expect("a pairing code");
    let join = {
        let service = Arc::clone(&phone_service);
        let session = Arc::clone(&phone_session);
        let code = code.clone();
        std::thread::spawn(move || {
            service.join_with_code(
                session,
                code,
                "Fictional Phone".to_string(),
                PASSWORD.as_bytes().to_vec(),
                None,
            )
        })
    };
    let (phone_offered, _, _) = desktop.admit(&code, desktop.state.head_revision());
    let joined = join
        .join()
        .expect("the phone join thread")
        .expect("the phone joins");
    assert_eq!(joined.entry_count, 1);
    assert_eq!(joined.revision, 1);
    assert!(joined.recovery_kit.is_some_and(|kit| !kit.is_empty()));
    assert_eq!(android_title(&phone_session), LOGIN_TITLE);

    android_edit(&phone_session, ANDROID_EDIT);
    let pushed = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone pushes its edit");
    assert_eq!(pushed.outcome, SyncOutcome::Pushed);
    assert_eq!(pushed.revision, 2);
    assert_eq!(pushed.device_count, 2);

    assert_eq!(desktop.pull(), 2, "the desktop pulls the phone edit");
    assert_eq!(desktop.item_title(), ANDROID_EDIT);
    assert_eq!(
        desktop_core_title(&phone_vault_path),
        ANDROID_EDIT,
        "the desktop core opens the Android file and finds the edit"
    );
    assert_eq!(
        android_session_title(&desktop_original_path),
        LOGIN_TITLE,
        "the Android session opens the desktop file"
    );

    desktop.set_item_title(DESKTOP_EDIT);
    assert_eq!(desktop.push(), 3, "the desktop pushes its edit");

    let pulled_edit = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone pulls the desktop edit");
    assert_eq!(pulled_edit.outcome, SyncOutcome::Pulled);
    assert_eq!(pulled_edit.revision, 3);
    assert_eq!(android_title(&phone_session), DESKTOP_EDIT);

    android_edit(&phone_session, ANDROID_SECOND_EDIT);
    desktop.set_item_title(DESKTOP_SECOND_EDIT);
    assert_eq!(desktop.push(), 4, "the desktop pushes its second edit");

    let conflicted = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone reports the conflict");
    assert_eq!(conflicted.outcome, SyncOutcome::Conflict);
    let details = phone_service
        .sync_conflict_details(Arc::clone(&phone_session))
        .expect("the phone reads the conflict");
    assert_eq!(details.this_device.revision, 3);
    assert_eq!(details.other_device.revision, 4);
    assert_eq!(details.other_device.device_label, "Desktop A");
    assert_eq!(details.this_device.entry_count, 1);
    assert_eq!(details.other_device.entry_count, 1);
    let kept = phone_service
        .sync_resolve_conflict(Arc::clone(&phone_session), SyncConflictChoice::OtherDevice)
        .expect("the phone keeps the other copy");
    assert_eq!(kept.revision, 4);
    assert_eq!(kept.entry_count, 1);
    assert_eq!(kept.recovery_copies.len(), 2);
    assert_eq!(android_title(&phone_session), DESKTOP_SECOND_EDIT);
    let current = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone is current");
    assert_eq!(current.outcome, SyncOutcome::UpToDate);
    assert_eq!(current.revision, 4);
    assert_eq!(desktop.pull(), 4);
    assert_eq!(desktop.item_title(), DESKTOP_SECOND_EDIT);
    assert_eq!(desktop.state.head_revision(), current.revision);

    let tablet_identity = DeviceIdentity::generate().expect("the tablet identity");
    let tablet_client = DesktopClient {
        origin: origin.clone(),
        token: TOKEN_C.to_string(),
        instance_key: instance_key.clone(),
    };
    let tablet_code = pake::generate_code().expect("a tablet pairing code");
    let tablet_offer = begin_newcomer(
        &tablet_identity,
        &tablet_client,
        &tablet_code,
        "Fictional Tablet",
    );
    let tablet_offered = desktop.wait_for_offered();
    let (tablet_answered, tablet_newcomer) = desktop.answer(&tablet_offered, &tablet_code);
    let tablet_confirmation = finish_newcomer(tablet_offer, &tablet_identity, &tablet_client);
    let _tablet_package = desktop.approve_newcomer(
        &tablet_offered,
        &tablet_newcomer,
        &URL_SAFE_NO_PAD.encode(&tablet_confirmation),
        tablet_answered,
        desktop.state.head_revision(),
    );
    assert_eq!(
        DeviceList::verify(&desktop.state.entries)
            .expect("the desktop list")
            .current()
            .len(),
        3
    );

    let list = DeviceList::verify(&desktop.state.entries).expect("the desktop list");
    let removal = remove_entry(&desktop.identity, &list, &tablet_identity.device_id)
        .expect("the desktop removes the tablet");
    let new_key = [0x4bu8; 32];
    let phone_member = list
        .member(&phone_offered.device_id)
        .expect("the phone member");
    let recipient = URL_SAFE_NO_PAD
        .decode(&phone_member.package_key)
        .expect("the phone package key");
    let sealed_key = seal_for_recipient(&new_key, &recipient, &vault_id, removal.epoch_after)
        .expect("the phone key package");
    let package = desktop.identity.sign_key_package(KeyPackageV3 {
        vault_id: vault_id.clone(),
        sender_device_id: desktop.identity.device_id.clone(),
        recipient_device_id: phone_member.device_id.clone(),
        vault_epoch: removal.epoch_after,
        entry_digest: removal.digest(),
        ciphertext: URL_SAFE_NO_PAD.encode(sealed_key),
        signature: String::new(),
    });
    desktop
        .client
        .remove(&desktop.identity, &removal, std::slice::from_ref(&package));
    desktop.state.entries.push(removal);

    let needs_key = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone learns about the new key");
    assert_eq!(needs_key.outcome, SyncOutcome::NeedsNewKey);
    let taken = phone_service
        .sync_take_new_key(Arc::clone(&phone_session), PASSWORD.as_bytes().to_vec())
        .expect("the phone takes the new key");
    assert_eq!(taken.vault_epoch, 2);
    assert!(!taken.recovery_kit.is_empty());
    let after = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone syncs with the new key");
    assert_eq!(after.outcome, SyncOutcome::UpToDate);
    assert_eq!(after.vault_epoch, 2);
    assert_eq!(after.device_count, 2);
    assert_eq!(after.revision, 4);
    assert_eq!(android_title(&phone_session), DESKTOP_SECOND_EDIT);

    let final_list = DeviceList::verify(&desktop.state.entries).expect("the final list");
    assert_eq!(final_list.current().len(), 2);
    let tablet_member = final_list
        .member(&tablet_identity.device_id)
        .expect("the tablet record");
    assert_ne!(tablet_member.removed_index, 0);
    assert!(!final_list
        .current()
        .iter()
        .any(|member| member.device_id == tablet_identity.device_id));

    phone_service
        .sync_acknowledge_recovery_kit(Arc::clone(&phone_session))
        .expect("the phone confirms its kit");
    let laptop_identity = DeviceIdentity::generate().expect("the laptop identity");
    let laptop_client = DesktopClient {
        origin,
        token: TOKEN_D.to_string(),
        instance_key,
    };
    let laptop_code = pake::generate_code().expect("a laptop pairing code");
    let laptop_offer = begin_newcomer(
        &laptop_identity,
        &laptop_client,
        &laptop_code,
        "Fictional Laptop",
    );
    let laptop_offered = desktop.wait_for_offered();
    let (laptop_answered, laptop_newcomer) = desktop.answer(&laptop_offered, &laptop_code);
    let laptop_confirmation = finish_newcomer(laptop_offer, &laptop_identity, &laptop_client);
    desktop.approve_newcomer(
        &laptop_offered,
        &laptop_newcomer,
        &URL_SAFE_NO_PAD.encode(&laptop_confirmation),
        laptop_answered,
        desktop.state.head_revision(),
    );

    let list = DeviceList::verify(&desktop.state.entries).expect("the desktop list");
    let departure = remove_entry(&desktop.identity, &list, &desktop.identity.device_id)
        .expect("the desktop leaves");
    let departed_key = [0x5cu8; 32];
    let departure_packages: Vec<KeyPackageV3> = [&phone_offered, &laptop_offered]
        .into_iter()
        .map(|member| {
            let recipient = URL_SAFE_NO_PAD
                .decode(&member.package_key)
                .expect("the package key");
            let sealed =
                seal_for_recipient(&departed_key, &recipient, &vault_id, departure.epoch_after)
                    .expect("the departed key package");
            desktop.identity.sign_key_package(KeyPackageV3 {
                vault_id: vault_id.clone(),
                sender_device_id: desktop.identity.device_id.clone(),
                recipient_device_id: member.device_id.clone(),
                vault_epoch: departure.epoch_after,
                entry_digest: departure.digest(),
                ciphertext: URL_SAFE_NO_PAD.encode(sealed),
                signature: String::new(),
            })
        })
        .collect();
    desktop
        .client
        .remove(&desktop.identity, &departure, &departure_packages);

    let asks_for_a_new_key = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone learns that the desktop left");
    assert_eq!(asks_for_a_new_key.outcome, SyncOutcome::NeedsNewKey);
    let replaced = phone_service
        .sync_take_new_key(Arc::clone(&phone_session), PASSWORD.as_bytes().to_vec())
        .expect("the phone replaces the departed key");
    assert_eq!(replaced.vault_epoch, 4);
    phone_service
        .sync_acknowledge_recovery_kit(Arc::clone(&phone_session))
        .expect("the phone confirms its newest kit");
    let published = phone_service
        .sync_now(Arc::clone(&phone_session))
        .expect("the phone publishes under its own key");
    assert_eq!(published.outcome, SyncOutcome::Pushed);
    assert_eq!(published.device_count, 2);
    assert_eq!(published.vault_epoch, 4);

    let served: PackageBody =
        serde_json::from_slice(&laptop_client.get(PATH_KEY_PACKAGE)).expect("the laptop package");
    let sealed = URL_SAFE_NO_PAD
        .decode(&served.package.ciphertext)
        .expect("the laptop ciphertext");
    let laptop_key: [u8; 32] = laptop_identity
        .open_key_package(&sealed, &vault_id, 4)
        .expect("the laptop opens the replacement")
        .as_slice()
        .try_into()
        .expect("a vault key");
    let newest = laptop_client.snapshot();
    let blob = CipherBlob {
        nonce: newest.header.nonce.clone(),
        ciphertext: newest.ciphertext.clone(),
    };
    let opens_with = |key: &[u8; 32]| {
        VaultLoader::open_snapshot(newest.header.version, key, &blob, &newest.header.aad()).is_ok()
    };
    assert!(opens_with(&laptop_key));
    assert!(!opens_with(&departed_key));
}
