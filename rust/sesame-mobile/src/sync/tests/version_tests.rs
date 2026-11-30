use std::sync::Arc;

use super::fake::{FakeProtector, RecordingPause, OFFICIAL_URL};
use super::link_tests::test_dir;
use super::transfer_tests::{
    install_state, local_change_digest, local_session, routine_for_version, RoutineWorld,
};
use crate::sync::{SyncFailure, SyncOutcome, SyncService};

fn sync_with(app_version: &str, minimum: &str) -> (SyncOutcome, Vec<String>) {
    let world = RoutineWorld::new();
    let (session, _directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine_for_version(&world, app_version);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_change_digest(&session),
    );
    world.lock().expect("world").minimum_android = Some(minimum.to_string());
    let before = server.requests().len();
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    let after = server.requests()[before..]
        .iter()
        .map(|request| request.endpoint().to_string())
        .collect();
    (status.outcome, after)
}

fn link_with(app_version: &str, minimum: &str) -> (Result<(), SyncFailure>, Vec<String>) {
    let world = RoutineWorld::new();
    world.lock().expect("world").minimum_android = Some(minimum.to_string());
    let (service, server, _protector) = routine_for_version(&world, app_version);
    let linked = service
        .link_official("a".repeat(32), "Android phone".to_string())
        .map(|_| ());
    let requests = server
        .requests()
        .iter()
        .map(|request| request.endpoint().to_string())
        .collect();
    (linked, requests)
}

#[test]
fn a_server_minimum_above_the_app_release_refuses_sync_and_sends_nothing_after_the_check() {
    let (outcome, requests) = sync_with("0.6.0", "0.6.1");
    assert_eq!(outcome, SyncOutcome::IncompatibleVersion);
    assert_eq!(requests, ["/v1/capabilities"]);
}

#[test]
fn a_server_minimum_above_the_app_release_refuses_linking_and_sends_no_code() {
    let (linked, requests) = link_with("0.6.0", "0.7.0");
    assert_eq!(linked, Err(SyncFailure::Incompatible));
    assert_eq!(requests, ["/v1/capabilities"]);
}

#[test]
fn a_minimum_equal_to_or_below_the_app_release_allows_sync_and_linking() {
    for minimum in ["0.6.0", "0.5.9", "0.0.1"] {
        let (outcome, requests) = sync_with("0.6.0", minimum);
        assert_eq!(outcome, SyncOutcome::UpToDate, "{minimum}");
        assert!(requests
            .iter()
            .any(|endpoint| endpoint.starts_with("/v1/sync/")));
        let (linked, requests) = link_with("0.6.0", minimum);
        assert_eq!(linked, Ok(()), "{minimum}");
        assert!(requests
            .iter()
            .any(|endpoint| endpoint == "/v1/desktop/link"));
    }
}

#[test]
fn versions_compare_by_number_and_not_by_text() {
    assert_eq!(sync_with("0.10.0", "0.9.0").0, SyncOutcome::UpToDate);
    assert_eq!(
        sync_with("0.9.0", "0.10.0").0,
        SyncOutcome::IncompatibleVersion
    );
}

#[test]
fn a_malformed_server_minimum_refuses_sync_and_linking() {
    for minimum in ["latest", "", "0.6", "0.6.x", "v0.6.0", " 0.6.0"] {
        let (outcome, requests) = sync_with("9.9.9", minimum);
        assert_eq!(outcome, SyncOutcome::IncompatibleVersion, "{minimum:?}");
        assert_eq!(requests, ["/v1/capabilities"], "{minimum:?}");
        let (linked, requests) = link_with("9.9.9", minimum);
        assert_eq!(linked, Err(SyncFailure::Incompatible), "{minimum:?}");
        assert!(
            !requests
                .iter()
                .any(|endpoint| endpoint == "/v1/desktop/link"),
            "{minimum:?}"
        );
    }
}

#[test]
fn the_service_refuses_an_app_version_that_is_not_a_release_number() {
    let keys = super::fake::FakeKeys::new(11, "official-key");
    for version in ["", "0.1", "latest", "0.1.0 debug"] {
        let built = SyncService::build(
            test_dir(),
            version.to_string(),
            OFFICIAL_URL.to_string(),
            keys.public_key(),
            super::fake::FakeServer::new(|_| super::fake::FakeReply::empty(500)),
            FakeProtector::new(),
            RecordingPause::new(),
        );
        assert!(
            matches!(built, Err(SyncFailure::InvalidInput)),
            "{version:?}"
        );
    }
}
