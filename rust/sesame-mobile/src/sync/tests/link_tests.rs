use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use super::fake::{
    endpoint_requests, link_response, FakeKeys, FakeProtector, FakeReply, FakeServer,
    RecordingPause, CUSTOM_URL, OFFICIAL_URL,
};
use crate::sync::tests::fake::no_authorization;
use crate::sync::{files, Inner, SyncFailure, SyncService};

pub(crate) fn service(
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    pause: Arc<RecordingPause>,
    keys: &FakeKeys,
) -> Arc<SyncService> {
    SyncService::build(
        test_dir(),
        "0.1.0".to_string(),
        OFFICIAL_URL.to_string(),
        keys.public_key(),
        server,
        protector,
        pause,
    )
    .expect("service")
}

pub(crate) fn inner(service: &Arc<SyncService>) -> &Arc<Inner> {
    &service.inner
}

pub(crate) fn test_dir() -> String {
    let dir = std::env::temp_dir().join(format!("sesame-sync-test-{}", sesame_core::random_id()));
    std::fs::create_dir_all(&dir).expect("directory");
    dir.to_string_lossy().into_owned()
}

#[test]
fn the_official_link_stores_a_protected_token_and_never_sends_it_to_the_capability_check() {
    let keys = FakeKeys::new(1, "official-key");
    let server = FakeServer::new({
        let capabilities = keys.capabilities(None);
        let instance = keys.instance("official-instance", "Sesame");
        move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
            "/v1/instance" => FakeReply::bytes(200, instance.clone()),
            "/v1/desktop/link" => link_response("Android phone"),
            _ => FakeReply::empty(404),
        }
    });
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    let status = service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    assert!(status.official);
    assert_eq!(status.device_name, "Android phone");
    assert_eq!(status.server_address, OFFICIAL_URL);
    let stored = files::read_connection(inner(&service))
        .expect("read")
        .expect("connection");
    assert_eq!(stored.token, "fictional-device-token");
    assert!(matches!(stored.target, files::Target::Official { .. }));
    let requests = server.requests();
    assert!(no_authorization(&requests, "/v1/capabilities"));
    assert!(!endpoint_requests(&requests, "/v1/desktop/link")
        .first()
        .expect("link request")
        .authorized());
}

#[test]
fn a_self_hosted_link_is_bound_to_the_pinned_origin() {
    let keys = FakeKeys::new(2, "home-key");
    let server = FakeServer::new({
        let capabilities = keys.capabilities(None);
        let instance = keys.instance("home-instance", "Fictional home server");
        move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
            "/v1/instance" => FakeReply::bytes(200, instance.clone()),
            "/v1/desktop/link" => link_response("Android phone"),
            _ => FakeReply::empty(404),
        }
    });
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    let code = "abcdefghijklmnopqrstuvwxyzABCDEF-_0123456789";
    let input = format!("{CUSTOM_URL}/pair#code={code}");
    let inspection = service
        .inspect_custom_server(input.clone())
        .expect("inspected");
    assert_eq!(inspection.fingerprint, keys.fingerprint());
    assert!(inspection.code_in_link);
    let status = service
        .link_custom_server(
            input,
            String::new(),
            keys.fingerprint(),
            "Android phone".to_string(),
        )
        .expect("linked");
    assert!(!status.official);
    let stored = files::read_connection(inner(&service))
        .expect("read")
        .expect("connection");
    assert_eq!(stored.token, "fictional-device-token");
    match &stored.target {
        files::Target::Custom { address, pin } => {
            assert_eq!(address.as_str(), CUSTOM_URL);
            assert_eq!(pin.fingerprint, keys.fingerprint());
        }
        files::Target::Official { .. } => panic!("custom target expected"),
    }
    let requests = server.requests();
    assert!(no_authorization(&requests, "/v1/instance"));
    assert!(no_authorization(&requests, "/v1/capabilities"));
}

#[test]
fn a_changed_server_key_is_refused_before_any_token_is_sent() {
    let keys = FakeKeys::new(3, "home-key");
    let other = FakeKeys::new(4, "other-key");
    let changed = Arc::new(AtomicBool::new(false));
    let source = Arc::clone(&changed);
    let server = FakeServer::new({
        let capabilities = keys.capabilities(None);
        let instance = keys.instance("home-instance", "Fictional home server");
        let other_instance = other.instance("home-instance", "Fictional home server");
        move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
            "/v1/instance" => {
                if source.load(Ordering::SeqCst) {
                    FakeReply::bytes(200, other_instance.clone())
                } else {
                    FakeReply::bytes(200, instance.clone())
                }
            }
            "/v1/desktop/link" => link_response("Android phone"),
            _ => FakeReply::empty(404),
        }
    });
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
        RecordingPause::new(),
        &keys,
    );
    let input = CUSTOM_URL.to_string();
    let status = service
        .link_custom_server(
            input,
            "abcdefghijklmnopqrstuvwxyzABCDEF-_0123456789".to_string(),
            keys.fingerprint(),
            "Android phone".to_string(),
        )
        .expect("linked");
    assert!(!status.official);
    let before = server.requests().len();
    changed.store(true, Ordering::SeqCst);
    let result = service.refresh_connection_status();
    assert_eq!(result, Err(SyncFailure::ServerRefused));
    let after = server.requests();
    assert!(after[before..].iter().all(|request| !request.authorized()));
}

#[test]
fn an_oversized_capability_document_is_refused_unread() {
    let keys = FakeKeys::new(5, "official-key");
    let server = FakeServer::new(move |request| match request.endpoint() {
        "/v1/capabilities" => FakeReply::bytes(200, vec![b'{'; 16 * 1024 + 1]),
        _ => FakeReply::empty(404),
    });
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
        RecordingPause::new(),
        &keys,
    );
    assert_eq!(
        service.link_official("a".repeat(32), "Android phone".to_string()),
        Err(SyncFailure::Incompatible)
    );
    assert!(server
        .requests()
        .iter()
        .all(|request| request.endpoint() != "/v1/desktop/link"));
}

#[test]
fn a_malformed_link_code_or_device_name_is_refused() {
    let keys = FakeKeys::new(6, "official-key");
    let server = FakeServer::new(|_| FakeReply::empty(404));
    let service = service(server, FakeProtector::new(), RecordingPause::new(), &keys);
    assert_eq!(
        service.link_official("short".to_string(), "Android phone".to_string()),
        Err(SyncFailure::InvalidInput)
    );
    assert_eq!(
        service.link_official("a".repeat(32), "Téléphone".to_string()),
        Err(SyncFailure::InvalidInput)
    );
}

#[test]
fn a_self_hosted_link_with_a_different_fingerprint_is_refused_before_the_code_is_sent() {
    let keys = FakeKeys::new(12, "home-key");
    let server = FakeServer::new({
        let capabilities = keys.capabilities(None);
        let instance = keys.instance("home-instance", "Fictional home server");
        move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
            "/v1/instance" => FakeReply::bytes(200, instance.clone()),
            "/v1/desktop/link" => link_response("Android phone"),
            _ => FakeReply::empty(404),
        }
    });
    let service = service(
        Arc::clone(&server),
        FakeProtector::new(),
        RecordingPause::new(),
        &keys,
    );
    assert_eq!(
        service.link_custom_server(
            CUSTOM_URL.to_string(),
            "abcdefghijklmnopqrstuvwxyzABCDEF-_0123456789".to_string(),
            "0".repeat(64),
            "Android phone".to_string(),
        ),
        Err(SyncFailure::ServerRefused)
    );
    assert!(server
        .requests()
        .iter()
        .all(|request| request.endpoint() != "/v1/desktop/link"));
}
