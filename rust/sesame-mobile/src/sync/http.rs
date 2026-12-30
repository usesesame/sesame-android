use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use rand::rngs::SysRng;
use rand::TryRng;
use sesame_sync::canonical::REQUEST_NONCE_BYTES;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::wire::{
    classify, request_signature_header, retry_after_secs, SyncError, BUSY_DEFAULT_SECS,
    RATE_LIMITED_DEFAULT_SECS,
};
use zeroize::Zeroize;

use crate::sync::{SyncHttpHeader, SyncHttpRequest, SyncTransport, SyncTransportError};

#[derive(Debug, PartialEq, Eq)]
pub(crate) enum CallProblem {
    Offline,
    TryLater(u64),
    TooLarge,
    VaultTooLarge,
    LinkEnded,
    Refused(String),
    Incompatible(String),
    Removed,
    NotActivated,
    NotFound,
    Conflict,
    StorageFull,
    Rejected,
}

impl CallProblem {
    pub(crate) fn message(&self) -> String {
        match self {
            Self::Offline => "Sesame could not reach Sesame Sync.".to_string(),
            Self::TryLater(_) => {
                "Sesame Sync is busy right now. Try again in a few seconds.".to_string()
            }
            Self::TooLarge => "Sesame Sync returned more data than it accepts.".to_string(),
            Self::VaultTooLarge => "This vault is too large for Sesame Sync.".to_string(),
            Self::LinkEnded => sesame_sync::wire::LINK_ENDED.to_string(),
            Self::Refused(message) | Self::Incompatible(message) => message.clone(),
            Self::Removed => "This device is no longer approved to sync.".to_string(),
            Self::NotActivated => "This device has not taken the new vault key yet.".to_string(),
            Self::NotFound => "That Sync record does not exist.".to_string(),
            Self::Conflict => "Another device changed this vault.".to_string(),
            Self::StorageFull => {
                "This vault is too large for the space the service gives it.".to_string()
            }
            Self::Rejected => "Sesame Sync could not complete that request.".to_string(),
        }
    }
}

fn from_sync_error(error: SyncError) -> CallProblem {
    match error {
        SyncError::SyncOff { .. }
        | SyncError::Unreachable
        | SyncError::NoAnswer
        | SyncError::CertificateUntrusted => CallProblem::Offline,
        SyncError::Busy { retry_after_secs } | SyncError::RateLimited { retry_after_secs } => {
            CallProblem::TryLater(retry_after_secs)
        }
        SyncError::TooLarge => CallProblem::VaultTooLarge,
        SyncError::LinkEnded => CallProblem::LinkEnded,
        SyncError::Conflict => CallProblem::Conflict,
        SyncError::NotApproved => CallProblem::Removed,
        SyncError::NotActivated => CallProblem::NotActivated,
        SyncError::NotEntitled => CallProblem::Refused(error.to_string()),
        SyncError::NotFound => CallProblem::NotFound,
        SyncError::StorageFull => CallProblem::StorageFull,
        SyncError::Rejected => CallProblem::Rejected,
        SyncError::ServerNeedsUpdate => CallProblem::Incompatible(error.to_string()),
        SyncError::PaymentDue
        | SyncError::ServerFull { .. }
        | SyncError::AccountSuspended { .. }
        | SyncError::ServerError
        | SyncError::Unrecognized
        | SyncError::SignatureRefused
        | SyncError::Replayed
        | SyncError::ServerProof(_) => CallProblem::Refused(error.to_string()),
        SyncError::Failed(message) => CallProblem::Refused(message),
    }
}

fn retry_after(headers: &std::collections::HashMap<String, String>) -> Option<&str> {
    headers.get("retry-after").map(String::as_str)
}

fn busy_problem(
    status: i32,
    headers: &std::collections::HashMap<String, String>,
) -> Option<CallProblem> {
    match status {
        429 => Some(CallProblem::TryLater(retry_after_secs(
            retry_after(headers),
            RATE_LIMITED_DEFAULT_SECS,
        ))),
        503 => Some(CallProblem::TryLater(retry_after_secs(
            retry_after(headers),
            BUSY_DEFAULT_SECS,
        ))),
        _ => None,
    }
}

fn transport_problem(error: SyncTransportError) -> CallProblem {
    match error {
        SyncTransportError::TooLarge => CallProblem::TooLarge,
        SyncTransportError::InvalidRequest => CallProblem::Rejected,
        SyncTransportError::Offline
        | SyncTransportError::Timeout
        | SyncTransportError::Refused
        | SyncTransportError::Tls => CallProblem::Offline,
    }
}

pub(crate) fn send_raw(
    transport: &Arc<dyn SyncTransport>,
    method: &str,
    url: String,
    headers: Vec<SyncHttpHeader>,
    body: Option<Vec<u8>>,
    max_response_bytes: i64,
) -> Result<Vec<u8>, CallProblem> {
    if max_response_bytes < 0 {
        return Err(CallProblem::Rejected);
    }
    let response = transport
        .execute(SyncHttpRequest {
            method: method.to_string(),
            url,
            headers,
            body,
            max_response_bytes,
        })
        .map_err(transport_problem)?;
    if !(100..=599).contains(&response.status) {
        return Err(CallProblem::Rejected);
    }
    if response.body.len() as i64 > max_response_bytes {
        return Err(CallProblem::TooLarge);
    }
    if let Some(problem) = busy_problem(response.status, &response.headers) {
        return Err(problem);
    }
    if (200..=299).contains(&response.status) {
        return Ok(response.body);
    }
    Err(CallProblem::Rejected)
}

fn unix_now() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |elapsed| elapsed.as_secs())
}

fn random_nonce() -> Result<String, CallProblem> {
    let mut nonce = [0u8; REQUEST_NONCE_BYTES];
    SysRng
        .try_fill_bytes(&mut nonce)
        .map_err(|_| CallProblem::Rejected)?;
    Ok(URL_SAFE_NO_PAD.encode(nonce))
}

pub(crate) fn send_token(
    transport: &Arc<dyn SyncTransport>,
    method: &str,
    url: String,
    token: &str,
    body: Option<Vec<u8>>,
    max_response_bytes: i64,
) -> Result<(i32, Vec<u8>), CallProblem> {
    let mut headers = vec![SyncHttpHeader {
        name: "Authorization".to_string(),
        value: format!("Sesame {token}"),
    }];
    if body.is_some() {
        headers.push(SyncHttpHeader {
            name: "Content-Type".to_string(),
            value: "application/json".to_string(),
        });
    }
    let response = transport
        .execute(SyncHttpRequest {
            method: method.to_string(),
            url,
            headers,
            body,
            max_response_bytes,
        })
        .map_err(transport_problem)?;
    if !(100..=599).contains(&response.status) {
        return Err(CallProblem::Rejected);
    }
    if response.body.len() as i64 > max_response_bytes {
        return Err(CallProblem::TooLarge);
    }
    if response.status == 429 {
        return Err(CallProblem::TryLater(retry_after_secs(
            retry_after(&response.headers),
            RATE_LIMITED_DEFAULT_SECS,
        )));
    }
    Ok((response.status, response.body))
}

pub(crate) struct Call {
    base_url: String,
    token: String,
    pub(crate) instance_key: String,
    entitlement_enforced: bool,
    transport: Arc<dyn SyncTransport>,
}

impl Drop for Call {
    fn drop(&mut self) {
        self.token.zeroize();
    }
}

impl Call {
    pub(crate) fn new(
        base_url: String,
        token: String,
        instance_key: String,
        entitlement_enforced: bool,
        transport: Arc<dyn SyncTransport>,
    ) -> Self {
        Self {
            base_url,
            token,
            instance_key,
            entitlement_enforced,
            transport,
        }
    }

    fn url(&self, path: &str) -> String {
        format!("{}{}", self.base_url, path)
    }

    fn headers(&self, signature: Option<String>, body: bool) -> Vec<SyncHttpHeader> {
        let mut headers = vec![SyncHttpHeader {
            name: "Authorization".to_string(),
            value: format!("Sesame {}", self.token),
        }];
        if let Some(signature) = signature {
            headers.push(SyncHttpHeader {
                name: "Sesame-Request-Signature".to_string(),
                value: signature,
            });
        }
        if body {
            headers.push(SyncHttpHeader {
                name: "Content-Type".to_string(),
                value: "application/json".to_string(),
            });
        }
        headers
    }

    fn classify(
        &self,
        status: i32,
        headers: &std::collections::HashMap<String, String>,
        body: &[u8],
    ) -> CallProblem {
        from_sync_error(classify(
            u16::try_from(status).unwrap_or(0),
            retry_after(headers),
            body,
            self.entitlement_enforced,
        ))
    }

    pub(crate) fn get(&self, path: &str, max_response_bytes: i64) -> Result<Vec<u8>, CallProblem> {
        let request = SyncHttpRequest {
            method: "GET".to_string(),
            url: self.url(path),
            headers: self.headers(None, false),
            body: None,
            max_response_bytes,
        };
        self.execute(request)
    }

    pub(crate) fn signed(
        &self,
        identity: &DeviceIdentity,
        method: &str,
        path: &str,
        body: Option<Vec<u8>>,
        max_response_bytes: i64,
    ) -> Result<Vec<u8>, CallProblem> {
        let raw = body.clone().unwrap_or_default();
        let nonce = random_nonce()?;
        let signature = request_signature_header(
            identity,
            method,
            path,
            &raw,
            &self.token,
            unix_now(),
            &nonce,
        );
        let request = SyncHttpRequest {
            method: method.to_string(),
            url: self.url(path),
            headers: self.headers(Some(signature), body.is_some()),
            body,
            max_response_bytes,
        };
        self.execute(request)
    }

    fn execute(&self, request: SyncHttpRequest) -> Result<Vec<u8>, CallProblem> {
        let status_request = request.clone();
        let response = self.transport.execute(request).map_err(transport_problem)?;
        if !(100..=599).contains(&response.status) {
            return Err(CallProblem::Rejected);
        }
        if response.body.len() as i64 > status_request.max_response_bytes {
            return Err(CallProblem::TooLarge);
        }
        if (200..=299).contains(&response.status) {
            return Ok(response.body);
        }
        Err(self.classify(response.status, &response.headers, &response.body))
    }
}
