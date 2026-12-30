use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use super::fake::{
    endpoint_requests, link_response, FakeKeys, FakeProtector, FakeReply, FakeServer,
    RecordingPause, CUSTOM_URL, OFFICIAL_URL,
};
use crate::sync::protector::{protected_files_exist, ProtectionAdapter};
use crate::sync::tests::fake::no_authorization;
use crate::sync::{files, Inner, SyncFailure, SyncService};
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::state::SyncState;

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

fn linking_server(keys: &FakeKeys) -> Arc<FakeServer> {
    let capabilities = keys.capabilities(None);
    let instance = keys.instance("home-instance", "Fictional home server");
    FakeServer::new(move |request| match request.endpoint() {
        "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
        "/v1/instance" => FakeReply::bytes(200, instance.clone()),
        "/v1/desktop/link" => link_response("Android phone"),
        "/v1/desktop/connection" => FakeReply::empty(204),
        _ => FakeReply::empty(404),
    })
}

fn link_requests(server: &Arc<FakeServer>) -> usize {
    endpoint_requests(&server.requests(), "/v1/desktop/link").len()
}

fn leave_sync_files(service: &Arc<SyncService>) {
    let inner = inner(service);
    let adapter = ProtectionAdapter::new(Arc::clone(&inner.protector));
    let identity = DeviceIdentity::generate().expect("identity");
    identity
        .save_with(&files::identity_path(&inner.dir), &adapter)
        .expect("identity saved");
    let state = SyncState::new("vaultAAAAAAAAAAAA01", &identity.device_id);
    sesame_sync::state::write_protected_with(&files::state_path(&inner.dir), &state, &adapter)
        .expect("state saved");
}

const SELF_HOSTED_CODE: &str = "abcdefghijklmnopqrstuvwxyzABCDEF-_0123456789";

fn link_self_hosted(service: &Arc<SyncService>, keys: &FakeKeys) -> Result<(), SyncFailure> {
    service
        .link_custom_server(
            CUSTOM_URL.to_string(),
            SELF_HOSTED_CODE.to_string(),
            keys.fingerprint(),
            "Android phone".to_string(),
        )
        .map(|_| ())
}

#[test]
fn a_phone_without_a_sync_key_makes_one_and_links_a_self_hosted_server() {
    let keys = FakeKeys::new(20, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::without_key();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    link_self_hosted(&service, &keys).expect("linked");
    assert!(protector.has_key());
    assert_eq!(protector.created.load(Ordering::SeqCst), 1);
    let stored = files::read_connection(inner(&service))
        .expect("read")
        .expect("connection");
    assert_eq!(stored.token, "fictional-device-token");
    assert_eq!(link_requests(&server), 1);
}

#[test]
fn a_phone_without_a_sync_key_makes_one_and_links_the_official_server() {
    let keys = FakeKeys::new(21, "official-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::without_key();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    assert_eq!(protector.created.load(Ordering::SeqCst), 1);
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_some());
}

#[test]
fn a_phone_links_again_after_unlinking() {
    let keys = FakeKeys::new(22, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::without_key();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    link_self_hosted(&service, &keys).expect("first link");
    assert!(service.unlink().expect("unlinked"));
    assert!(!protector.has_key());
    assert!(!protected_files_exist(&inner(&service).dir));
    link_self_hosted(&service, &keys).expect("linked again");
    assert_eq!(protector.created.load(Ordering::SeqCst), 2);
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_some());
}

#[test]
fn a_removed_phone_links_again_after_removing_sync() {
    let keys = FakeKeys::new(23, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::without_key();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    link_self_hosted(&service, &keys).expect("first link");
    leave_sync_files(&service);
    assert!(service.unlink().is_ok());
    assert!(!files::identity_path(&inner(&service).dir).exists());
    assert!(!files::state_path(&inner(&service).dir).exists());
    link_self_hosted(&service, &keys).expect("linked again");
    assert!(protector.has_key());
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_some());
}

#[test]
fn an_invalidated_key_with_no_sync_files_is_replaced_before_linking() {
    let keys = FakeKeys::new(24, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::new();
    protector.invalidate();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    link_self_hosted(&service, &keys).expect("linked");
    assert_eq!(protector.created.load(Ordering::SeqCst), 1);
}

#[test]
fn a_lost_key_with_sync_files_left_is_reported_before_the_code_is_spent() {
    let keys = FakeKeys::new(25, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    leave_sync_files(&service);
    let identity_before =
        std::fs::read(files::identity_path(&inner(&service).dir)).expect("identity");
    protector.lose_key();
    assert_eq!(
        link_self_hosted(&service, &keys),
        Err(SyncFailure::IdentityLost)
    );
    assert_eq!(
        service.link_official("a".repeat(32), "Android phone".to_string()),
        Err(SyncFailure::IdentityLost)
    );
    assert_eq!(link_requests(&server), 0);
    assert!(!protector.has_key());
    assert_eq!(protector.created.load(Ordering::SeqCst), 0);
    assert_eq!(
        std::fs::read(files::identity_path(&inner(&service).dir)).expect("identity"),
        identity_before
    );
    assert!(!files::connection_path(&inner(&service).dir).exists());
}

#[test]
fn a_lost_key_with_a_stored_link_is_reported_and_never_replaced() {
    let keys = FakeKeys::new(26, "home-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    link_self_hosted(&service, &keys).expect("linked");
    let stored = std::fs::read(files::connection_path(&inner(&service).dir)).expect("connection");
    protector.lose_key();
    assert!(matches!(
        files::read_connection(inner(&service)),
        Err(SyncFailure::IdentityLost)
    ));
    assert_eq!(
        link_self_hosted(&service, &keys),
        Err(SyncFailure::IdentityLost)
    );
    assert_eq!(
        service.link_official("a".repeat(32), "Android phone".to_string()),
        Err(SyncFailure::IdentityLost)
    );
    assert_eq!(link_requests(&server), 1);
    assert!(!protector.has_key());
    assert_eq!(protector.created.load(Ordering::SeqCst), 0);
    assert_eq!(
        std::fs::read(files::connection_path(&inner(&service).dir)).expect("connection"),
        stored
    );
}

#[test]
fn a_link_that_cannot_be_saved_says_so_and_releases_the_server_link() {
    let keys = FakeKeys::new(27, "official-key");
    let server = linking_server(&keys);
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
    std::fs::create_dir(files::connection_path(&inner(&service).dir)).expect("blocked path");
    assert_eq!(
        service.link_official("a".repeat(32), "Android phone".to_string()),
        Err(SyncFailure::LinkNotSaved)
    );
    let requests = server.requests();
    let released = endpoint_requests(&requests, "/v1/desktop/connection");
    assert_eq!(released.len(), 1);
    assert_eq!(released[0].method, "DELETE");
    assert!(released[0].authorized());
    assert!(files::connection_path(&inner(&service).dir).is_dir());
    assert!(!files::identity_path(&inner(&service).dir).exists());
}

#[test]
fn an_old_or_long_lived_server_document_is_refused_before_the_code_is_sent() {
    let now = time::OffsetDateTime::now_utc();
    for (issued, expires) in [
        (
            now - time::Duration::hours(1),
            now + time::Duration::minutes(1),
        ),
        (now, now + time::Duration::days(365)),
    ] {
        let keys = FakeKeys::new(5, "official-key");
        let document = keys.capabilities_for(None, issued, expires);
        let server = FakeServer::new(move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, document.clone()),
            "/v1/desktop/link" => link_response("Android phone"),
            _ => FakeReply::empty(404),
        });
        let service = service(
            Arc::clone(&server),
            FakeProtector::new(),
            RecordingPause::new(),
            &keys,
        );
        assert!(service
            .link_official("a".repeat(32), "Android phone".to_string())
            .is_err());
        assert_eq!(link_requests(&server), 0);
    }
}
