use sesame_core::types::{
    DesktopLinkResponse, DesktopServiceStatusResponse, ServiceConnectionFile,
};
use sesame_sync::capabilities::{
    require_instance, require_linking_enabled, require_sync_enabled, verify_capability_envelope,
    CapabilityError, Document, MAX_CAPABILITY_BYTES,
};
use sesame_sync::server_address::{
    normalized_fingerprint, parse_pairing_input, validate_pairing_code, PairingInput, ServerAddress,
};
use sesame_sync::server_trust::{
    check_pinned_instance, parse_instance, pin_key, InstanceInfo, ServerFailure, MAX_INSTANCE_BYTES,
};
use zeroize::Zeroize;

use crate::sync::files::{
    bind_token, read_connection, remove_connection, write_connection, StoredConnection, Target,
};
use crate::sync::http::{Call, CallProblem};
use crate::sync::protector::{require_key, KeyUse};
use crate::sync::{
    Inner, SyncConnectionStatus, SyncFailure, SyncInspection, SyncLinkStatus,
    SERVICE_RESPONSE_LIMIT,
};

const LINK_CODE_MIN_LENGTH: usize = 32;
const LINK_CODE_MAX_LENGTH: usize = 128;
const MAX_DEVICE_NAME_BYTES: usize = 64;

fn validate_link_code(raw: &str) -> Result<String, SyncFailure> {
    let code = raw.trim();
    if !(LINK_CODE_MIN_LENGTH..=LINK_CODE_MAX_LENGTH).contains(&code.len()) {
        return Err(SyncFailure::InvalidInput);
    }
    Ok(code.to_string())
}

pub(crate) fn validate_device_name(raw: &str) -> Result<String, SyncFailure> {
    let name = raw.trim();
    if name.is_empty()
        || name.len() > MAX_DEVICE_NAME_BYTES
        || !name.bytes().all(|byte| (0x20..=0x7e).contains(&byte))
    {
        return Err(SyncFailure::InvalidInput);
    }
    Ok(name.to_string())
}

fn fetch_capabilities<F>(inner: &Inner, base_url: &str, verify: F) -> Result<Document, SyncFailure>
where
    F: FnOnce(&[u8], time::OffsetDateTime) -> Result<Document, CapabilityError>,
{
    let url = format!("{base_url}/v1/capabilities");
    let body = crate::sync::http::send_raw(
        &inner.transport,
        "GET",
        url,
        Vec::new(),
        None,
        MAX_CAPABILITY_BYTES as i64,
    )
    .map_err(|error| capability_problem(inner, error))?;
    verify(&body, time::OffsetDateTime::now_utc()).map_err(|error| match error {
        CapabilityError::Untrusted => SyncFailure::ServerRefused,
        CapabilityError::ClockDifference => SyncFailure::ServerRefused,
        CapabilityError::Unreachable | CapabilityError::CertificateUntrusted => {
            SyncFailure::Offline
        }
        CapabilityError::Refused { .. }
        | CapabilityError::SyncOff
        | CapabilityError::DesktopTooOld
        | CapabilityError::Unavailable(_) => SyncFailure::Incompatible,
    })
}

fn capability_problem(inner: &Inner, problem: CallProblem) -> SyncFailure {
    match problem {
        CallProblem::Offline => SyncFailure::Offline,
        CallProblem::TryLater(_) => SyncFailure::TryLater,
        CallProblem::TooLarge | CallProblem::Rejected | CallProblem::NotFound => {
            SyncFailure::Incompatible
        }
        other => inner.refused_to_failure(other),
    }
}

fn fetch_instance(inner: &Inner, address: &ServerAddress) -> Result<InstanceInfo, SyncFailure> {
    let url = format!("{}/v1/instance", address.as_str());
    let body = crate::sync::http::send_raw(
        &inner.transport,
        "GET",
        url,
        Vec::new(),
        None,
        MAX_INSTANCE_BYTES as i64,
    )
    .map_err(|problem| match problem {
        CallProblem::Offline => SyncFailure::Offline,
        CallProblem::TryLater(_) => SyncFailure::TryLater,
        _ => SyncFailure::Incompatible,
    })?;
    parse_instance(&body, &inner.app_version, sesame_sync::ANDROID_PLATFORM).map_err(|failure| {
        match failure {
            ServerFailure::Unreachable | ServerFailure::CertificateUntrusted => {
                SyncFailure::Offline
            }
            ServerFailure::RateLimited { .. } => SyncFailure::TryLater,
            ServerFailure::KeyChanged => SyncFailure::ServerRefused,
            ServerFailure::LinkMismatch => SyncFailure::ServerRefused,
            ServerFailure::ClockDifference(_) => SyncFailure::ServerRefused,
            ServerFailure::ServerError
            | ServerFailure::Unrecognized
            | ServerFailure::ServerOutdated(_)
            | ServerFailure::Incompatible(_)
            | ServerFailure::Invalid(_) => SyncFailure::Incompatible,
        }
    })
}

fn inspect_address(
    inner: &Inner,
    address: &ServerAddress,
    link_fingerprint: Option<&str>,
) -> Result<InstanceInfo, SyncFailure> {
    let info = fetch_instance(inner, address)?;
    if let Some(expected) = link_fingerprint {
        if info.fingerprint != expected {
            return Err(SyncFailure::ServerRefused);
        }
    }
    let document = fetch_capabilities(inner, address.as_str(), |body, now| {
        verify_capability_envelope(body, info.key(), Some(&info.capability_key_id), now)
    })?;
    require_instance(&document, &info.instance_id).map_err(|_| SyncFailure::ServerRefused)?;
    require_linking_enabled(&document, &inner.app_version, sesame_sync::ANDROID_PLATFORM)
        .map_err(|_| SyncFailure::Incompatible)?;
    Ok(info)
}

fn pinned_document(
    inner: &Inner,
    address: &ServerAddress,
    pin: &sesame_core::types::CustomServerPin,
) -> Result<Document, SyncFailure> {
    let info = fetch_instance(inner, address)?;
    check_pinned_instance(&info, pin).map_err(|failure| match failure {
        ServerFailure::KeyChanged => SyncFailure::ServerRefused,
        _ => SyncFailure::Incompatible,
    })?;
    let document = fetch_capabilities(inner, address.as_str(), |body, now| {
        verify_capability_envelope(body, info.key(), Some(&pin.capability_key_id), now)
    })?;
    require_instance(&document, &pin.instance_id).map_err(|_| SyncFailure::ServerRefused)?;
    Ok(document)
}

fn official_document(inner: &Inner) -> Result<Document, SyncFailure> {
    let pin = inner.official_pin()?;
    let key = pin_key(&pin).ok_or(SyncFailure::NotConfigured)?;
    fetch_capabilities(inner, inner.official_address.as_str(), |body, now| {
        verify_capability_envelope(body, &key, None, now)
    })
}

fn store_link(
    inner: &Inner,
    mut linked: DesktopLinkResponse,
    api_base_url: String,
    token_bytes: Vec<u8>,
    custom_server: Option<sesame_core::types::CustomServerPin>,
    official: bool,
) -> Result<SyncLinkStatus, SyncFailure> {
    let mut token_bytes = token_bytes;
    let expires_at = expiry_seconds(linked.expires_at.as_deref());
    let file = ServiceConnectionFile {
        format_version: sesame_core::SERVICE_CONNECTION_FORMAT_VERSION,
        api_base_url,
        protected_token: String::new(),
        device_id: linked.device.device_id.clone(),
        device_name: linked.device.device_name.clone(),
        expires_at,
        custom_server: custom_server.clone(),
    };
    let server_address = file.api_base_url.clone();
    let device_name = file.device_name.clone();
    let result = write_connection(inner, file, token_bytes.clone());
    token_bytes.zeroize();
    if result.is_err() {
        let _ = crate::sync::http::send_token(
            &inner.transport,
            "DELETE",
            format!("{server_address}/v1/desktop/connection"),
            &linked.access_token,
            None,
            SERVICE_RESPONSE_LIMIT,
        );
    }
    linked.access_token.zeroize();
    result.map_err(|_| SyncFailure::LinkNotSaved)?;
    Ok(SyncLinkStatus {
        device_name,
        server_address,
        server_name: custom_server
            .as_ref()
            .map(|pin| pin.name.clone())
            .filter(|name| !name.is_empty()),
        server_fingerprint: custom_server.map(|pin| pin.fingerprint),
        expires_at,
        sync_available: linked.sync_available,
        official,
    })
}

fn expiry_seconds(value: Option<&str>) -> Option<u64> {
    value
        .and_then(|text| {
            time::OffsetDateTime::parse(text, &time::format_description::well_known::Rfc3339).ok()
        })
        .and_then(|moment| u64::try_from(moment.unix_timestamp()).ok())
}

fn parse_link_response(body: &[u8]) -> Result<DesktopLinkResponse, SyncFailure> {
    let mut linked: DesktopLinkResponse =
        serde_json::from_slice(body).map_err(|_| SyncFailure::ServerRefused)?;
    if linked.access_token.is_empty()
        || linked.device.device_id.is_empty()
        || linked.device.device_name.is_empty()
    {
        linked.access_token.zeroize();
        return Err(SyncFailure::ServerRefused);
    }
    Ok(linked)
}

fn link_request(
    inner: &Inner,
    base_url: &str,
    code: &str,
    device_name: &str,
) -> Result<DesktopLinkResponse, SyncFailure> {
    let body = serde_json::to_vec(&serde_json::json!({
        "code": code,
        "deviceName": device_name,
    }))
    .map_err(|_| SyncFailure::Internal)?;
    let raw = crate::sync::http::send_raw(
        &inner.transport,
        "POST",
        format!("{base_url}/v1/desktop/link"),
        vec![crate::sync::SyncHttpHeader {
            name: "Content-Type".to_string(),
            value: "application/json".to_string(),
        }],
        Some(body),
        SERVICE_RESPONSE_LIMIT,
    )
    .map_err(|problem| link_problem(inner, problem))?;
    parse_link_response(&raw)
}

fn link_problem(inner: &Inner, problem: CallProblem) -> SyncFailure {
    match problem {
        CallProblem::Offline => SyncFailure::Offline,
        CallProblem::TryLater(_) => SyncFailure::TryLater,
        CallProblem::TooLarge | CallProblem::Rejected | CallProblem::NotFound => {
            SyncFailure::ServerRefused
        }
        other => inner.refused_to_failure(other),
    }
}

pub(crate) fn link_official(
    inner: &Inner,
    code: &str,
    device_name: &str,
) -> Result<SyncLinkStatus, SyncFailure> {
    let code = validate_link_code(code)?;
    let name = validate_device_name(device_name)?;
    let document = official_document(inner)?;
    require_linking_enabled(&document, &inner.app_version, sesame_sync::ANDROID_PLATFORM)
        .map_err(|_| SyncFailure::Incompatible)?;
    inner.retirement.reopen_when_idle(&inner.coordinator);
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let linked = link_request(inner, inner.official_address.as_str(), &code, &name)?;
    let token = linked.access_token.as_bytes().to_vec();
    let result = store_link(
        inner,
        linked,
        inner.official_address.as_str().to_string(),
        token,
        None,
        true,
    );
    result
}

pub(crate) fn inspect_custom_server(
    inner: &Inner,
    input: &str,
) -> Result<SyncInspection, SyncFailure> {
    let parsed = parse_pairing_input(input).map_err(|_| SyncFailure::InvalidInput)?;
    parsed
        .address
        .refuse_official_host(Some(inner.official_address.as_str()))
        .map_err(|_| SyncFailure::InvalidInput)?;
    let info = inspect_address(inner, &parsed.address, parsed.fingerprint.as_deref())?;
    Ok(SyncInspection {
        address: parsed.address.as_str().to_string(),
        name: info.name,
        version: info.version,
        fingerprint: info.fingerprint,
        fingerprint_in_link: parsed.fingerprint.is_some(),
        code_in_link: parsed.code.is_some(),
        plain_http: parsed.address.is_plain_http(),
    })
}

fn resolved_code(parsed: &PairingInput, typed: &str) -> Result<String, SyncFailure> {
    match (&parsed.code, typed.trim()) {
        (Some(from_link), "") => Ok(from_link.clone()),
        (None, typed) => validate_pairing_code(typed).map_err(|_| SyncFailure::InvalidInput),
        (Some(from_link), typed)
            if validate_pairing_code(typed).as_deref() == Ok(from_link.as_str()) =>
        {
            Ok(from_link.clone())
        }
        _ => Err(SyncFailure::InvalidInput),
    }
}

pub(crate) fn link_custom_server(
    inner: &Inner,
    input: &str,
    code: &str,
    confirmed_fingerprint: &str,
    device_name: &str,
) -> Result<SyncLinkStatus, SyncFailure> {
    let parsed = parse_pairing_input(input).map_err(|_| SyncFailure::InvalidInput)?;
    parsed
        .address
        .refuse_official_host(Some(inner.official_address.as_str()))
        .map_err(|_| SyncFailure::InvalidInput)?;
    if read_connection(inner)?.is_some() {
        return Err(SyncFailure::InvalidInput);
    }
    let code = resolved_code(&parsed, code)?;
    let name = validate_device_name(device_name)?;
    let confirmed =
        normalized_fingerprint(confirmed_fingerprint).ok_or(SyncFailure::InvalidInput)?;
    let info = inspect_address(inner, &parsed.address, parsed.fingerprint.as_deref())?;
    if info.fingerprint != confirmed {
        return Err(SyncFailure::ServerRefused);
    }
    inner.retirement.reopen_when_idle(&inner.coordinator);
    require_key(&inner.dir, &inner.protector, KeyUse::Write)?;
    let linked = link_request(inner, parsed.address.as_str(), &code, &name)?;
    let bound = bind_token(&parsed.address, &linked.access_token);
    let pin = info.pin();
    let result = store_link(
        inner,
        linked,
        parsed.address.as_str().to_string(),
        bound,
        Some(pin),
        false,
    );
    result
}

pub(crate) fn connect(inner: &Inner) -> Result<Call, SyncFailure> {
    let stored = read_connection(inner)?.ok_or(SyncFailure::NotConfigured)?;
    let token = stored.token.clone();
    let target = match &stored.target {
        Target::Official { base_url } => Target::Official {
            base_url: base_url.clone(),
        },
        Target::Custom { address, pin } => Target::Custom {
            address: address.clone(),
            pin: pin.clone(),
        },
    };
    match target {
        Target::Official { base_url } => {
            if !crate::sync::skips_capabilities(inner) {
                let document = official_document(inner)?;
                require_sync_enabled(&document, &inner.app_version, sesame_sync::ANDROID_PLATFORM)
                    .map_err(|_| SyncFailure::Incompatible)?;
            }
            Ok(Call::new(
                base_url,
                token,
                inner.official_key.clone(),
                true,
                inner.run_transport(),
            ))
        }
        Target::Custom { address, pin } => {
            let document = pinned_document(inner, &address, &pin)?;
            require_sync_enabled(&document, &inner.app_version, sesame_sync::ANDROID_PLATFORM)
                .map_err(|_| SyncFailure::Incompatible)?;
            Ok(Call::new(
                address.as_str().to_string(),
                token,
                pin.capability_public_key,
                false,
                inner.run_transport(),
            ))
        }
    }
}

fn expired(expires_at: Option<u64>) -> bool {
    expires_at.is_some_and(|expires_at| {
        u64::try_from(time::OffsetDateTime::now_utc().unix_timestamp())
            .is_ok_and(|now| expires_at <= now)
    })
}

fn status_from(
    stored: &StoredConnection,
    connected: bool,
    state: &str,
    sync_available: bool,
) -> SyncConnectionStatus {
    let server_address = match &stored.target {
        Target::Official { .. } => None,
        Target::Custom { address, .. } => Some(address.as_str().to_string()),
    };
    let pin = stored.file.custom_server.as_ref();
    SyncConnectionStatus {
        connected,
        state: state.to_string(),
        device_name: Some(stored.file.device_name.clone()),
        expires_at: stored.file.expires_at,
        server_address,
        server_name: pin
            .map(|pin| pin.name.clone())
            .filter(|name| !name.is_empty()),
        server_fingerprint: pin.map(|pin| pin.fingerprint.clone()),
        sync_available,
    }
}

pub(crate) fn connection_status(inner: &Inner) -> Result<SyncConnectionStatus, SyncFailure> {
    let stored = match read_connection(inner)? {
        Some(stored) => stored,
        None => {
            return Ok(SyncConnectionStatus {
                connected: false,
                state: "disconnected".to_string(),
                device_name: None,
                expires_at: None,
                server_address: None,
                server_name: None,
                server_fingerprint: None,
                sync_available: false,
            })
        }
    };
    let state = if expired(stored.file.expires_at) {
        "expired"
    } else {
        "connected"
    };
    Ok(status_from(&stored, true, state, false))
}

fn heartbeat_body(inner: &Inner) -> Vec<u8> {
    serde_json::to_vec(&serde_json::json!({
        "appVersion": inner.app_version,
        "platform": "android",
        "architecture": std::env::consts::ARCH,
        "updateChannel": "release",
        "protocolVersion": 1,
        "browserHelperCapable": false,
        "browserHelperObserved": false,
    }))
    .unwrap_or_default()
}

pub(crate) fn refresh_connection_status(
    inner: &Inner,
) -> Result<SyncConnectionStatus, SyncFailure> {
    let stored = match read_connection(inner)? {
        Some(stored) => stored,
        None => return connection_status(inner),
    };
    if let Target::Custom { address, pin } = &stored.target {
        pinned_document(inner, address, pin)?;
    }
    let base_url = stored.target.base_url().to_string();
    let heartbeat = crate::sync::http::send_token(
        &inner.transport,
        "POST",
        format!("{base_url}/v1/desktop/heartbeat"),
        &stored.token,
        Some(heartbeat_body(inner)),
        SERVICE_RESPONSE_LIMIT,
    );
    let heartbeat_status = match heartbeat {
        Ok((status, _)) => status,
        Err(CallProblem::Offline) => return Ok(status_from(&stored, true, "offline", false)),
        Err(CallProblem::TryLater(_)) => {
            return Ok(status_from(&stored, true, "rateLimited", false))
        }
        Err(_) => return Ok(status_from(&stored, true, "needsAttention", false)),
    };
    if heartbeat_status == 401 {
        remove_connection(inner)?;
        let state = if expired(stored.file.expires_at) {
            "expired"
        } else {
            "revoked"
        };
        return Ok(SyncConnectionStatus {
            connected: false,
            state: state.to_string(),
            device_name: None,
            expires_at: None,
            server_address: None,
            server_name: None,
            server_fingerprint: None,
            sync_available: false,
        });
    }
    let response = crate::sync::http::send_token(
        &inner.transport,
        "GET",
        format!("{base_url}/v1/desktop/status"),
        &stored.token,
        None,
        SERVICE_RESPONSE_LIMIT,
    );
    let body = match response {
        Ok((status, body)) if (200..=299).contains(&status) => body,
        Ok((423, _)) => return Ok(status_from(&stored, true, "suspended", false)),
        Ok((429, _)) => return Ok(status_from(&stored, true, "rateLimited", false)),
        Ok((status, _)) if status >= 500 => {
            return Ok(status_from(&stored, true, "serviceUnavailable", false))
        }
        Ok((401, _)) => {
            remove_connection(inner)?;
            let state = if expired(stored.file.expires_at) {
                "expired"
            } else {
                "revoked"
            };
            return Ok(SyncConnectionStatus {
                connected: false,
                state: state.to_string(),
                device_name: None,
                expires_at: None,
                server_address: None,
                server_name: None,
                server_fingerprint: None,
                sync_available: false,
            });
        }
        Ok(_) => return Ok(status_from(&stored, true, "needsAttention", false)),
        Err(CallProblem::Offline) => return Ok(status_from(&stored, true, "offline", false)),
        Err(_) => return Ok(status_from(&stored, true, "needsAttention", false)),
    };
    let status: DesktopServiceStatusResponse =
        serde_json::from_slice(&body).map_err(|_| SyncFailure::ServerRefused)?;
    let state = if !status.connected {
        if expired(stored.file.expires_at) {
            "expired"
        } else {
            "revoked"
        }
    } else if expired(stored.file.expires_at) {
        "expired"
    } else {
        "connected"
    };
    Ok(SyncConnectionStatus {
        connected: status.connected,
        state: state.to_string(),
        device_name: Some(status.device.device_name),
        expires_at: stored.file.expires_at,
        server_address: match &stored.target {
            Target::Official { .. } => None,
            Target::Custom { address, .. } => Some(address.as_str().to_string()),
        },
        server_name: stored
            .file
            .custom_server
            .as_ref()
            .map(|pin| pin.name.clone())
            .filter(|name| !name.is_empty()),
        server_fingerprint: stored
            .file
            .custom_server
            .as_ref()
            .map(|pin| pin.fingerprint.clone()),
        sync_available: status.sync_available,
    })
}

fn revoke_stored(inner: &Inner, stored: Option<StoredConnection>) -> bool {
    let Some(stored) = stored else {
        return true;
    };
    let pinned = match &stored.target {
        Target::Official { .. } => true,
        Target::Custom { address, pin } => pinned_document(inner, address, pin).is_ok(),
    };
    let base_url = stored.target.base_url().to_string();
    pinned
        && crate::sync::http::send_token(
            &inner.transport,
            "DELETE",
            format!("{base_url}/v1/desktop/connection"),
            &stored.token,
            None,
            SERVICE_RESPONSE_LIMIT,
        )
        .is_ok()
}

pub(crate) fn revoke_connection(inner: &Inner) -> bool {
    match read_connection(inner) {
        Ok(stored) => revoke_stored(inner, stored),
        Err(_) => false,
    }
}

pub(crate) fn unlink(inner: &Inner) -> Result<bool, SyncFailure> {
    let revoked = revoke_stored(inner, read_connection(inner)?);
    remove_connection(inner)?;
    crate::sync::files::remove_state(&inner.dir)?;
    crate::sync::files::remove_identity(&inner.dir)?;
    crate::sync::files::remove_journal(&inner.dir)?;
    inner
        .protector
        .delete_key()
        .map_err(|_| SyncFailure::StorageFailed)?;
    Ok(revoked)
}
