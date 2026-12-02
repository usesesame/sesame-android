use std::sync::Arc;

use super::fake::{FakeReply, FakeServer};
use super::link_tests::inner;
use super::transfer_tests::{joined_world, state_of, Joined, RoutineWorld};
use crate::sync::files;
use crate::sync::protector::ProtectionAdapter;
use crate::sync::SyncOutcome;

fn checkpoint_posts(server: &Arc<FakeServer>, after: usize) -> Vec<serde_json::Value> {
    server.requests()[after..]
        .iter()
        .filter(|request| request.endpoint() == "/v1/sync/checkpoints" && request.method == "POST")
        .map(|request| request.json::<serde_json::Value>()["checkpoint"].clone())
        .collect()
}

fn pulled_then_rolled_back() -> Joined {
    let joined = joined_world();
    {
        let mut world = joined.world.lock().expect("world");
        let mut payload = super::transfer_tests::fixture_payload();
        payload.vault_name = "Fictional newer vault".to_string();
        payload.revision += 1;
        world.add_payload(&payload);
    }
    let status = joined
        .service
        .sync_now(Arc::clone(&joined.session))
        .expect("pulled");
    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(state_of(&joined.service).head_revision(), 2);
    roll_back(&joined.world);
    joined
}

fn roll_back(world: &Arc<std::sync::Mutex<RoutineWorld>>) {
    let mut world = world.lock().expect("world");
    world.headers.pop();
    world.current = 1;
}

#[test]
fn a_phone_that_finds_the_server_behind_it_leaves_its_own_signed_checkpoint() {
    let joined = pulled_then_rolled_back();
    let before = joined.server.requests().len();

    let status = joined
        .service
        .sync_now(Arc::clone(&joined.session))
        .expect("status");

    assert_eq!(status.outcome, SyncOutcome::ForkAlarm);
    let posted = checkpoint_posts(&joined.server, before);
    assert_eq!(posted.len(), 1);
    let state = state_of(&joined.service);
    assert_eq!(posted[0]["headerRevision"], 2);
    assert_eq!(
        posted[0]["deviceListIndex"],
        state.list().expect("list").head()
    );
    assert_eq!(
        posted[0]["deviceId"],
        joined.world.lock().expect("world").identity.device_id
    );
    let recorded = state.last_checkpoint.expect("recorded");
    assert_eq!(recorded.header_revision, 2);
}

#[test]
fn a_failure_that_is_not_a_fork_leaves_no_evidence_checkpoint() {
    let joined = joined_world();
    joined.world.lock().expect("world").overrides.push((
        "POST",
        "/v1/sync/snapshots",
        FakeReply::json(413, serde_json::json!({"error":{"code":"sync_too_large"}})),
    ));
    joined
        .session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional local edit".to_string();
            core.commit(changed)
        })
        .expect("edit");
    let before = joined.server.requests().len();

    let status = joined
        .service
        .sync_now(Arc::clone(&joined.session))
        .expect("status");

    assert_eq!(status.outcome, SyncOutcome::TooLarge);
    assert!(checkpoint_posts(&joined.server, before).is_empty());
}

#[test]
fn no_evidence_checkpoint_when_the_server_shows_this_phone_not_activated_or_approved() {
    for (state, activated) in [("approved", false), ("pending", true)] {
        let joined = pulled_then_rolled_back();
        {
            let mut world = joined.world.lock().expect("world");
            world.device_state = state.to_string();
            world.activated = activated;
        }
        let before = joined.server.requests().len();

        let status = joined
            .service
            .sync_now(Arc::clone(&joined.session))
            .expect("status");

        assert_eq!(status.outcome, SyncOutcome::ForkAlarm, "{state}");
        assert!(
            checkpoint_posts(&joined.server, before).is_empty(),
            "{state}"
        );
    }
}

#[test]
fn a_refused_evidence_checkpoint_keeps_the_fork_and_the_stored_record() {
    let joined = pulled_then_rolled_back();
    let mut cleared = state_of(&joined.service);
    cleared.last_checkpoint = None;
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(&joined.service).dir),
        &cleared,
        &ProtectionAdapter::new(Arc::clone(&inner(&joined.service).protector)),
    )
    .expect("state saved");
    joined.world.lock().expect("world").overrides.push((
        "POST",
        "/v1/sync/checkpoints",
        FakeReply::json(
            503,
            serde_json::json!({"error":{"code":"sync_unavailable"}}),
        ),
    ));

    let status = joined
        .service
        .sync_now(Arc::clone(&joined.session))
        .expect("status");

    assert_eq!(status.outcome, SyncOutcome::ForkAlarm);
    assert_eq!(state_of(&joined.service).last_checkpoint, None);
}

#[test]
fn history_the_service_no_longer_keeps_has_its_own_state_applies_nothing_and_leaves_evidence() {
    let joined = joined_world();
    {
        let mut world = joined.world.lock().expect("world");
        let mut payload = super::transfer_tests::fixture_payload();
        for name in ["Fictional missed vault", "Fictional newest vault"] {
            payload.vault_name = name.to_string();
            payload.revision += 1;
            world.add_payload(&payload);
        }
        world.headers.remove(1);
    }
    let before_name = joined.session.vault_name().expect("name");
    let before = joined.server.requests().len();

    let status = joined
        .service
        .sync_now(Arc::clone(&joined.session))
        .expect("status");

    assert_eq!(status.outcome, SyncOutcome::HistoryNotKept);
    assert_eq!(
        status.alarm.as_deref(),
        Some(crate::sync::SYNC_HISTORY_NOT_KEPT_MESSAGE)
    );
    assert_eq!(joined.session.vault_name().expect("name"), before_name);
    assert_eq!(state_of(&joined.service).head_revision(), 1);
    let posted = checkpoint_posts(&joined.server, before);
    assert_eq!(posted.len(), 1);
    assert_eq!(posted[0]["headerRevision"], 1);
}
