use std::sync::Arc;

use sesame_sync::state::payload_digest;

use super::fake::{FakeKeys, FakeProtector, FakeReply, FakeServer, RecordingPause, OFFICIAL_URL};
use crate::error::MobileError;
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::tests::link_tests::{inner, service, test_dir};
use crate::sync::SyncOutcome;

fn session() -> (Arc<VaultSession>, crate::test_support::TestDir) {
    let directory = crate::test_support::TestDir::new();
    let path = crate::test_support::write_fixture(&directory);
    let session =
        VaultSession::unlock(path, super::fake::PASSWORD.as_bytes().to_vec()).expect("unlocked");
    (session, directory)
}

#[test]
fn a_pulled_result_is_refused_after_the_vault_locks() {
    let (session, _directory) = session();
    let epoch = session
        .with_core(|core| Ok(core.sync_epoch()))
        .expect("epoch");
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    session.lock();
    let result = session.with_core(|core| core.sync_commit_payload(epoch, payload));
    assert!(matches!(result, Err(MobileError::SyncStale)));
}

#[test]
fn a_pulled_result_is_refused_after_the_vault_changes() {
    let (session, _directory) = session();
    let epoch = session
        .with_core(|core| Ok(core.sync_epoch()))
        .expect("epoch");
    let mut payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    payload.vault_name = "Fictional changed vault".to_string();
    session
        .with_core(|core| core.commit(payload.clone()))
        .expect("commit");
    let result = session.with_core(|core| core.sync_commit_payload(epoch, payload));
    assert!(matches!(result, Err(MobileError::SyncStale)));
}

#[test]
fn an_invalidated_protector_key_reports_identity_lost_and_creates_no_identity() {
    let keys = FakeKeys::new(7, "official-key");
    let server = FakeServer::new({
        let capabilities = keys.capabilities(None);
        move |request| match request.endpoint() {
            "/v1/capabilities" => FakeReply::bytes(200, capabilities.clone()),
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
    let dir = inner(&service).dir.clone();
    let identity_path = files::identity_path(&dir);
    std::fs::write(&identity_path, b"fictional protected identity").expect("identity");
    let before = std::fs::read(&identity_path).expect("identity");
    protector.invalidate();
    let (session, _directory) = session();
    let status = service.sync_now(Arc::clone(&session)).expect("status");
    assert_eq!(status.outcome, SyncOutcome::IdentityLost);
    assert_eq!(std::fs::read(&identity_path).expect("identity"), before);
    let _ = OFFICIAL_URL;
}

#[test]
fn a_fresh_device_without_sync_state_is_not_enrolled() {
    let keys = FakeKeys::new(8, "official-key");
    let server = FakeServer::new(move |_| FakeReply::empty(404));
    let service = service(server, FakeProtector::new(), RecordingPause::new(), &keys);
    let (session, _directory) = session();
    assert_eq!(
        service.sync_now(session),
        Err(crate::sync::SyncFailure::NotEnrolled)
    );
    let _ = test_dir();
    let _ = payload_digest(b"fictional");
}
