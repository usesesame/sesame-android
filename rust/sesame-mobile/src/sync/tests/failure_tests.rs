use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use serde_json::json;

use super::fake::{FakeReply, FakeServer};
use super::transfer_tests::{
    install_state, local_change_digest, local_session, routine, snapshot_posts, state_of,
    RoutineWorld,
};
use crate::session::VaultSession;
use crate::sync::{SyncOutcome, SyncService};
use crate::test_support::TestDir;

struct EditedPhone {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<SyncService>,
    server: Arc<FakeServer>,
    session: Arc<VaultSession>,
    directory: TestDir,
    synced_digest: String,
}

fn edited_phone() -> EditedPhone {
    let world = RoutineWorld::new();
    let (session, directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let synced_digest = local_change_digest(&session);
    install_state(
        &service,
        &world.lock().expect("world"),
        synced_digest.clone(),
    );
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional edit waiting to sync".to_string();
            core.commit(changed)
        })
        .expect("edit");
    EditedPhone {
        world,
        service,
        server,
        session,
        directory,
        synced_digest,
    }
}

fn reply_with_retry(status: i32, code: &str, retry_after: Option<&str>) -> FakeReply {
    let mut reply = FakeReply::json(status, json!({"error": {"code": code}}));
    if let Some(value) = retry_after {
        reply.headers = HashMap::from([("retry-after".to_string(), value.to_string())]);
    }
    reply
}

impl EditedPhone {
    fn refuse(&self, method: &'static str, path: &'static str, reply: FakeReply) {
        self.world
            .lock()
            .expect("world")
            .overrides
            .push((method, path, reply));
    }

    fn heal(&self) {
        self.world.lock().expect("world").overrides.clear();
    }

    fn assert_edit_kept_and_not_synced(&self) {
        assert_eq!(
            self.session.vault_name().expect("name"),
            "Fictional edit waiting to sync"
        );
        let reopened = VaultSession::unlock(
            self.directory
                .path("vault.sesame")
                .to_string_lossy()
                .into_owned(),
            super::fake::PASSWORD.as_bytes().to_vec(),
        )
        .expect("reopened");
        assert_eq!(
            reopened.vault_name().expect("name"),
            "Fictional edit waiting to sync"
        );
        let state = state_of(&self.service);
        assert_eq!(state.payload_digest, self.synced_digest);
        assert_eq!(state.head_revision(), 1);
        assert_eq!(self.world.lock().expect("world").current, 1);
    }

    fn assert_next_sync_uploads(&self) {
        self.heal();
        let status = self
            .service
            .sync_now(Arc::clone(&self.session))
            .expect("sync");
        assert_eq!(status.outcome, SyncOutcome::Pushed);
        assert_eq!(self.world.lock().expect("world").current, 2);
    }
}

#[test]
fn a_busy_server_during_upload_keeps_the_edit_unsynced_and_says_when_to_retry() {
    let phone = edited_phone();
    phone.refuse(
        "POST",
        "/v1/sync/snapshots",
        reply_with_retry(503, "rate_limit_unavailable", Some("42")),
    );

    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::TryLater);
    assert_eq!(status.retry_after_secs, Some(42));
    phone.assert_edit_kept_and_not_synced();
    phone.assert_next_sync_uploads();
}

#[test]
fn a_rate_limited_read_keeps_the_edit_and_falls_back_to_the_default_wait() {
    let phone = edited_phone();
    phone.refuse(
        "GET",
        "/v1/sync/state",
        reply_with_retry(429, "too_many_attempts", Some("later")),
    );

    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::TryLater);
    assert_eq!(
        status.retry_after_secs,
        Some(sesame_sync::wire::RATE_LIMITED_DEFAULT_SECS)
    );
    assert_eq!(snapshot_posts(&phone.server), 0);
    phone.assert_edit_kept_and_not_synced();
    phone.assert_next_sync_uploads();
}

#[test]
fn a_retry_wait_is_clamped_to_the_desktop_bounds() {
    let phone = edited_phone();
    phone.refuse(
        "GET",
        "/v1/sync/state",
        reply_with_retry(503, "sync_unavailable", Some("86400")),
    );
    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");
    assert_eq!(status.outcome, SyncOutcome::TryLater);
    assert_eq!(
        status.retry_after_secs,
        Some(sesame_sync::wire::RETRY_AFTER_MAX_SECS)
    );
}

#[test]
fn a_server_that_says_the_vault_is_too_large_keeps_the_edit_unsynced() {
    for code in ["sync_too_large", "sync_storage_limit_reached"] {
        let phone = edited_phone();
        phone.refuse(
            "POST",
            "/v1/sync/snapshots",
            reply_with_retry(413, code, None),
        );

        let status = phone
            .service
            .sync_now(Arc::clone(&phone.session))
            .expect("sync");

        assert_eq!(status.outcome, SyncOutcome::TooLarge, "{code}");
        assert_eq!(
            status.alarm.as_deref(),
            Some(crate::sync::SYNC_TOO_LARGE_MESSAGE)
        );
        phone.assert_edit_kept_and_not_synced();
        phone.assert_next_sync_uploads();
    }
}

#[test]
fn a_vault_over_the_sync_limit_is_refused_before_anything_is_sent() {
    let phone = edited_phone();
    phone
        .session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional edit waiting to sync".to_string();
            changed.entries[0].notes = Some(
                "fictional note "
                    .repeat(sesame_sync::canonical::MAX_CIPHERTEXT_BYTES as usize / 15 + 1),
            );
            core.commit(changed)
        })
        .expect("large edit");

    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::TooLarge);
    assert_eq!(snapshot_posts(&phone.server), 0);
    let state = state_of(&phone.service);
    assert_eq!(state.payload_digest, phone.synced_digest);
    assert!(state.pending_upload.is_none());
}

#[test]
fn an_ended_link_stops_sync_and_keeps_the_edit_unsynced() {
    let phone = edited_phone();
    phone.refuse(
        "GET",
        "/v1/sync/state",
        reply_with_retry(401, "not_authenticated", None),
    );

    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::LinkEnded);
    assert_eq!(
        status.alarm.as_deref(),
        Some(crate::sync::SYNC_LINK_ENDED_MESSAGE)
    );
    assert_eq!(snapshot_posts(&phone.server), 0);
    phone.assert_edit_kept_and_not_synced();
}

#[test]
fn a_busy_capability_check_is_a_try_later_outcome() {
    let phone = edited_phone();
    phone.refuse(
        "GET",
        "/v1/capabilities",
        reply_with_retry(503, "unavailable", Some("7")),
    );

    let status = phone
        .service
        .sync_now(Arc::clone(&phone.session))
        .expect("sync");

    assert_eq!(status.outcome, SyncOutcome::TryLater);
    assert!(!phone
        .server
        .requests()
        .iter()
        .any(|request| request.endpoint().starts_with("/v1/sync/")));
    phone.assert_edit_kept_and_not_synced();
}
