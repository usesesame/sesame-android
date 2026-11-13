use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use crate::sync::SyncHttpRequest;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use ed25519_dalek::{Signer, SigningKey};
use serde_json::json;
use sesame_sync::server_address::fingerprint_of_public_key;

use crate::sync::{
    Pause, SyncDeviceProtector, SyncHttpResponse, SyncProtectionError, SyncTransport,
    SyncTransportError,
};

pub(crate) const OFFICIAL_URL: &str = "https://official.example.test";
pub(crate) const CUSTOM_URL: &str = "https://home.example.test";
pub(crate) const VAULT_ID: &str = "vaultAAAAAAAAAAAA01";
pub(crate) const PASSWORD: &str = "fictional-otter-meadow-42";

#[derive(Clone)]
pub(crate) struct Recorded {
    pub(crate) method: String,
    pub(crate) url: String,
    pub(crate) headers: HashMap<String, String>,
    pub(crate) body: Vec<u8>,
}

impl Recorded {
    pub(crate) fn endpoint(&self) -> &str {
        match self.url.find("/v1/") {
            Some(index) => &self.url[index..],
            None => &self.url,
        }
    }

    pub(crate) fn authorized(&self) -> bool {
        self.headers
            .get("authorization")
            .is_some_and(|value| value.starts_with("Sesame "))
    }

    pub(crate) fn json<T: serde::de::DeserializeOwned>(&self) -> T {
        serde_json::from_slice(&self.body).expect("request body")
    }
}

#[derive(Clone)]
pub(crate) struct FakeReply {
    pub(crate) status: i32,
    pub(crate) headers: HashMap<String, String>,
    pub(crate) body: Vec<u8>,
}

impl FakeReply {
    pub(crate) fn empty(status: i32) -> Self {
        Self {
            status,
            headers: HashMap::new(),
            body: Vec::new(),
        }
    }

    pub(crate) fn json(status: i32, value: serde_json::Value) -> Self {
        Self {
            status,
            headers: HashMap::from([("content-type".to_string(), "application/json".to_string())]),
            body: serde_json::to_vec(&value).expect("json"),
        }
    }

    pub(crate) fn bytes(status: i32, body: Vec<u8>) -> Self {
        Self {
            status,
            headers: HashMap::new(),
            body,
        }
    }
}

pub(crate) struct FakeServer {
    pub(crate) requests: Mutex<Vec<Recorded>>,
    handler: Box<dyn Fn(&Recorded) -> FakeReply + Send + Sync>,
}

impl FakeServer {
    pub(crate) fn new(
        handler: impl Fn(&Recorded) -> FakeReply + Send + Sync + 'static,
    ) -> Arc<Self> {
        Arc::new(Self {
            requests: Mutex::new(Vec::new()),
            handler: Box::new(handler),
        })
    }

    pub(crate) fn requests(&self) -> Vec<Recorded> {
        self.requests.lock().expect("requests").clone()
    }
}

impl SyncTransport for FakeServer {
    fn execute(&self, request: SyncHttpRequest) -> Result<SyncHttpResponse, SyncTransportError> {
        if request.max_response_bytes < 0 {
            return Err(SyncTransportError::InvalidRequest);
        }
        let headers = request
            .headers
            .iter()
            .map(|header| (header.name.to_ascii_lowercase(), header.value.clone()))
            .collect::<HashMap<_, _>>();
        let recorded = Recorded {
            method: request.method.clone(),
            url: request.url.clone(),
            headers,
            body: request.body.clone().unwrap_or_default(),
        };
        self.requests
            .lock()
            .expect("requests")
            .push(recorded.clone());
        let reply = (self.handler)(&recorded);
        Ok(SyncHttpResponse {
            status: reply.status,
            headers: reply.headers,
            body: reply.body,
        })
    }
}

pub(crate) struct FakeProtector {
    pub(crate) invalid: AtomicBool,
    pub(crate) deleted: AtomicBool,
}

impl FakeProtector {
    pub(crate) fn new() -> Arc<Self> {
        Arc::new(Self {
            invalid: AtomicBool::new(false),
            deleted: AtomicBool::new(false),
        })
    }

    pub(crate) fn invalidate(&self) {
        self.invalid.store(true, Ordering::SeqCst);
    }
}

impl SyncDeviceProtector for FakeProtector {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        if self.invalid.load(Ordering::SeqCst) {
            return Err(SyncProtectionError::KeyInvalidated);
        }
        let mut out = vec![1u8];
        out.extend_from_slice(&plaintext);
        Ok(out)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        if self.invalid.load(Ordering::SeqCst) {
            return Err(SyncProtectionError::KeyInvalidated);
        }
        match blob.split_first() {
            Some((1, rest)) => Ok(rest.to_vec()),
            Some(_) => Err(SyncProtectionError::UnsupportedVersion),
            None => Err(SyncProtectionError::Malformed),
        }
    }

    fn ensure_available(&self) -> Result<(), SyncProtectionError> {
        if self.invalid.load(Ordering::SeqCst) {
            return Err(SyncProtectionError::KeyInvalidated);
        }
        Ok(())
    }

    fn delete_key(&self) -> Result<bool, SyncProtectionError> {
        self.deleted.store(true, Ordering::SeqCst);
        Ok(true)
    }
}

pub(crate) struct RecordingPause {
    pub(crate) durations: Mutex<Vec<Duration>>,
}

impl RecordingPause {
    pub(crate) fn new() -> Arc<Self> {
        Arc::new(Self {
            durations: Mutex::new(Vec::new()),
        })
    }

    pub(crate) fn slept(&self) -> Vec<Duration> {
        self.durations.lock().expect("pause").clone()
    }
}

impl Pause for RecordingPause {
    fn pause(&self, duration: Duration) {
        self.durations.lock().expect("pause").push(duration);
    }
}

pub(crate) struct FakeKeys {
    pub(crate) signing: SigningKey,
    pub(crate) key_id: String,
}

impl FakeKeys {
    pub(crate) fn new(seed: u8, key_id: &str) -> Self {
        Self {
            signing: SigningKey::from_bytes(&[seed; 32]),
            key_id: key_id.to_string(),
        }
    }

    pub(crate) fn public_key(&self) -> String {
        URL_SAFE_NO_PAD.encode(self.signing.verifying_key().to_bytes())
    }

    pub(crate) fn fingerprint(&self) -> String {
        fingerprint_of_public_key(&self.signing.verifying_key().to_bytes())
    }

    pub(crate) fn capabilities(&self, minimum_android: Option<&str>) -> Vec<u8> {
        let mut payload = json!({
            "schemaVersion": 1,
            "minimumDesktopVersion": "0.0.1",
            "features": {"desktopLinking": true, "sync": true},
            "expiresAt": "2099-01-01T00:00:00Z",
            "issuedAt": "2026-01-01T00:00:00Z",
            "instanceId": "home-instance",
        });
        if let Some(minimum) = minimum_android {
            payload["minimumAndroidVersion"] = json!(minimum);
        }
        self.signed(&payload)
    }

    pub(crate) fn signed(&self, payload: &serde_json::Value) -> Vec<u8> {
        let bytes = serde_json::to_vec(payload).expect("payload");
        let signature = self.signing.sign(&bytes);
        serde_json::to_vec(&json!({
            "payload": URL_SAFE_NO_PAD.encode(&bytes),
            "signature": URL_SAFE_NO_PAD.encode(signature.to_bytes()),
            "keyId": self.key_id,
        }))
        .expect("envelope")
    }

    pub(crate) fn instance(&self, instance_id: &str, name: &str) -> Vec<u8> {
        serde_json::to_vec(&json!({
            "instanceId": instance_id,
            "name": name,
            "version": "1.0.0",
            "apiVersion": 1,
            "minimumClientVersion": "0.0.1",
            "capabilityKeyId": self.key_id,
            "capabilityPublicKey": self.public_key(),
            "fingerprint": self.fingerprint(),
        }))
        .expect("instance")
    }

    pub(crate) fn receipt(&self, header: &sesame_sync::header::Header, accepted_at: u64) -> String {
        let payload = sesame_sync::request::Receipt {
            vault_id: &header.vault_id,
            revision: header.revision,
            header_digest: &header.digest(),
            vault_epoch: header.vault_epoch,
            accepted_at,
        }
        .signing_payload();
        URL_SAFE_NO_PAD.encode(self.signing.sign(&payload).to_bytes())
    }
}

pub(crate) fn link_response(device_name: &str) -> FakeReply {
    FakeReply::json(
        200,
        json!({
            "accessToken": "fictional-device-token",
            "device": {
                "deviceId": "deviceBBBBBBBBBBBB02",
                "deviceName": device_name,
            },
            "syncAvailable": true,
            "expiresAt": "2099-01-01T00:00:00Z",
        }),
    )
}

pub(crate) fn no_authorization(requests: &[Recorded], endpoint: &str) -> bool {
    requests
        .iter()
        .filter(|request| request.endpoint() == endpoint)
        .all(|request| !request.authorized())
}

pub(crate) fn endpoint_requests<'a>(requests: &'a [Recorded], endpoint: &str) -> Vec<&'a Recorded> {
    requests
        .iter()
        .filter(|request| request.endpoint() == endpoint)
        .collect()
}
