use std::sync::{Arc, Mutex};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::VaultPayload;
use sesame_sync::state::{change_digest, payload_digest};

use super::fake::{FakeProtector, FakeServer, RecordingPause, OFFICIAL_URL};
use super::link_tests::inner;
use super::transfer_tests::{
    install_state, local_change_digest, local_digest, local_session, routine, snapshot_posts,
    state_of, RoutineWorld,
};
use crate::session::VaultSession;
use crate::sync::{SyncFailure, SyncOutcome, SyncService};
use crate::test_support::TestDir;

const DESKTOP_0_5_3_VAULT: &[u8] =
    include_bytes!("../../../tests/fixtures/compatibility/v0.5.3.sesame");
const DESKTOP_0_5_3_PASSWORD: &str = "fictional master password 01";
const DESKTOP_0_5_3_VAULT_ID: &str = "BZF1Ft1TGFeWdcwF";

fn stored_format_10() -> (VaultPayload, [u8; 32]) {
    let file = VaultLoader::parse(DESKTOP_0_5_3_VAULT).expect("format 10 file");
    assert_eq!(file.format_version, 10);
    let key = VaultLoader::unwrap_key(&file, Credential::MasterPassword(DESKTOP_0_5_3_PASSWORD))
        .expect("key");
    let original = VaultLoader::authenticate(&file, Credential::VaultKey(&key)).expect("payload");
    (original.payload().clone(), *key)
}

fn upgraded_elsewhere() -> VaultPayload {
    let opened = VaultLoader::load(
        DESKTOP_0_5_3_VAULT,
        Credential::MasterPassword(DESKTOP_0_5_3_PASSWORD),
    )
    .expect("opened");
    assert!(opened.migrated);
    let mut payload = opened.payload.clone();
    payload.revision += 1;
    payload
}

fn digest_0_5_3_stored(payload: &VaultPayload) -> String {
    payload_digest(&serde_json::to_vec(payload).expect("payload bytes"))
}

fn edited(payload: &VaultPayload, name: &str) -> VaultPayload {
    let mut next = payload.clone();
    next.vault_name = name.to_string();
    next.revision += 1;
    next
}

struct UpgradeRun {
    world: Arc<Mutex<RoutineWorld>>,
    service: Arc<SyncService>,
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    directory: TestDir,
    path: String,
}

fn format_10_phone(server_history: &[VaultPayload], stored_digest: String) -> UpgradeRun {
    let (_, key) = stored_format_10();
    let world = RoutineWorld::for_vault(key, DESKTOP_0_5_3_VAULT_ID.to_string());
    for payload in server_history {
        world.lock().expect("world").add_payload(payload);
    }
    let (service, server, protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(&service, &world.lock().expect("world"), stored_digest);
    let directory = TestDir::new();
    let path = directory.path("vault.sesame");
    std::fs::write(&path, DESKTOP_0_5_3_VAULT).expect("format 10 vault");
    UpgradeRun {
        world,
        service,
        server,
        protector,
        directory,
        path: path.to_string_lossy().into_owned(),
    }
}

impl UpgradeRun {
    fn unlock(&self) -> Arc<VaultSession> {
        VaultSession::unlock_with_sync(
            self.path.clone(),
            DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
            Arc::clone(&self.service),
        )
        .expect("unlocked")
    }

    fn upgrade_file(&self) -> std::path::PathBuf {
        crate::sync::upgrade::upgrade_path(&inner(&self.service).dir)
    }

    fn format_on_disk(&self) -> u8 {
        VaultLoader::parse(&std::fs::read(&self.path).expect("vault"))
            .expect("vault file")
            .format_version
    }

    fn restarted_service(&self) -> Arc<SyncService> {
        let keys = self.world.lock().expect("world").keys.clone();
        let transport: Arc<dyn crate::sync::SyncTransport> = self.server.clone();
        let protector: Arc<dyn crate::sync::SyncDeviceProtector> = self.protector.clone();
        SyncService::build(
            inner(&self.service).dir.to_string_lossy().into_owned(),
            "0.1.0".to_string(),
            OFFICIAL_URL.to_string(),
            keys.public_key(),
            transport,
            protector,
            RecordingPause::new(),
        )
        .expect("service")
    }
}

fn conflict_copies(service: &Arc<SyncService>) -> usize {
    std::fs::read_dir(sesame_sync::conflict_backup::backup_dir(
        &inner(service).dir,
    ))
    .map(|entries| {
        entries
            .flatten()
            .filter(|entry| {
                entry
                    .file_name()
                    .to_string_lossy()
                    .contains("-other-device-")
            })
            .count()
    })
    .unwrap_or(0)
}

#[test]
fn a_phone_at_the_server_head_uploads_nothing_after_the_format_upgrade() {
    let (original, _) = stored_format_10();
    let run = format_10_phone(
        std::slice::from_ref(&original),
        digest_0_5_3_stored(&original),
    );
    let session = run.unlock();
    assert_eq!(run.format_on_disk(), 11);

    let status = run.service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(run.world.lock().expect("world").current, 1);
    assert_eq!(
        state_of(&run.service).payload_digest,
        local_change_digest(&session)
    );
    assert!(!run.upgrade_file().exists());
}

#[test]
fn a_phone_behind_the_server_downloads_after_the_upgrade_without_a_conflict() {
    let (original, _) = stored_format_10();
    let newer = edited(&original, "Fictional edit from another 0.5.3 desktop");
    let run = format_10_phone(&[original.clone(), newer], digest_0_5_3_stored(&original));
    let session = run.unlock();

    let status = run.service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(status.revision, 2);
    assert_eq!(
        session.vault_name().expect("name"),
        "Fictional edit from another 0.5.3 desktop"
    );
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(conflict_copies(&run.service), 0);
}

#[test]
fn the_second_device_to_upgrade_downloads_the_first_upgrade_without_a_conflict() {
    let (original, _) = stored_format_10();
    let run = format_10_phone(
        &[original.clone(), upgraded_elsewhere()],
        digest_0_5_3_stored(&original),
    );
    let session = run.unlock();

    let status = run.service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(conflict_copies(&run.service), 0);
    assert_eq!(state_of(&run.service).head_revision(), 2);
    let again = run.service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(again.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&run.server), 0);
}

#[test]
fn an_edit_made_before_the_upgrade_still_uploads() {
    let (original, _) = stored_format_10();
    let last_synced = edited(&original, "Fictional name before the 0.5.3 edit");
    let run = format_10_phone(
        std::slice::from_ref(&last_synced),
        digest_0_5_3_stored(&last_synced),
    );
    let session = run.unlock();

    let status = run.service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(snapshot_posts(&run.server), 1);
    assert_eq!(run.world.lock().expect("world").current, 2);
    assert_eq!(session.vault_name().expect("name"), original.vault_name);
}

#[test]
fn an_edit_made_before_the_upgrade_conflicts_when_the_server_moved() {
    let (original, _) = stored_format_10();
    let last_synced = edited(&original, "Fictional name before the 0.5.3 edit");
    let other = edited(&last_synced, "Fictional edit from another device");
    let run = format_10_phone(
        &[last_synced.clone(), other],
        digest_0_5_3_stored(&last_synced),
    );
    let session = run.unlock();

    let status = run.service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Conflict);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert_eq!(session.vault_name().expect("name"), original.vault_name);
    assert_eq!(conflict_copies(&run.service), 0);
    run.service
        .sync_resolve_conflict(
            Arc::clone(&session),
            crate::sync::SyncConflictChoice::ThisDevice,
        )
        .expect("resolved");
    assert_eq!(conflict_copies(&run.service), 1);
}

#[test]
fn the_upgrade_digests_survive_a_lock_and_a_restart_before_the_next_sync() {
    let (original, _) = stored_format_10();
    let run = format_10_phone(
        std::slice::from_ref(&original),
        digest_0_5_3_stored(&original),
    );
    let busy = inner(&run.service)
        .coordinator
        .begin_manual()
        .expect("claimed");
    let session = run.unlock();
    drop(busy);
    assert_eq!(run.format_on_disk(), 11);
    assert!(run.upgrade_file().exists());
    assert_eq!(
        state_of(&run.service).payload_digest,
        digest_0_5_3_stored(&original)
    );
    session.lock();
    drop(session);

    let restarted = run.restarted_service();
    let reopened =
        VaultSession::unlock(run.path.clone(), DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec())
            .expect("reopened");
    let status = restarted.sync_now(Arc::clone(&reopened)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&run.server), 0);
    assert!(!run.upgrade_file().exists());
    assert_eq!(
        state_of(&restarted).payload_digest,
        local_change_digest(&reopened)
    );
}

#[test]
fn without_the_remembered_digests_the_upgrade_would_look_like_an_edit() {
    let (original, _) = stored_format_10();
    let run = format_10_phone(
        std::slice::from_ref(&original),
        digest_0_5_3_stored(&original),
    );
    let busy = inner(&run.service)
        .coordinator
        .begin_manual()
        .expect("claimed");
    let session = run.unlock();
    drop(busy);
    session.lock();
    std::fs::remove_file(run.upgrade_file()).expect("upgrade file");
    let reopened =
        VaultSession::unlock(run.path.clone(), DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec())
            .expect("reopened");

    let status = run.service.sync_now(Arc::clone(&reopened)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pushed);
}

#[test]
fn forgetting_sync_state_forgets_the_upgrade_digests() {
    let (original, _) = stored_format_10();
    let run = format_10_phone(
        std::slice::from_ref(&original),
        digest_0_5_3_stored(&original),
    );
    let busy = inner(&run.service)
        .coordinator
        .begin_manual()
        .expect("claimed");
    let _session = run.unlock();
    drop(busy);
    assert!(run.upgrade_file().exists());

    run.service.unlink().expect("unlinked");

    assert!(!run.upgrade_file().exists());
    assert!(run.directory.path("vault.sesame").exists());
}

#[test]
fn an_unlock_without_sync_state_records_no_upgrade_digests() {
    let (original, key) = stored_format_10();
    let world = RoutineWorld::for_vault(key, DESKTOP_0_5_3_VAULT_ID.to_string());
    world.lock().expect("world").add_payload(&original);
    let (service, _server, _protector) = routine(&world);
    let directory = TestDir::new();
    let path = directory.path("vault.sesame");
    std::fs::write(&path, DESKTOP_0_5_3_VAULT).expect("format 10 vault");
    let busy = inner(&service).coordinator.begin_manual().expect("claimed");
    let _session = VaultSession::unlock_with_sync(
        path.to_string_lossy().into_owned(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
        Arc::clone(&service),
    )
    .expect("unlocked");
    drop(busy);
    assert!(!crate::sync::upgrade::upgrade_path(&inner(&service).dir).exists());
}

#[test]
fn copying_a_password_is_not_a_sync_edit() {
    let world = RoutineWorld::new();
    let (session, _directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_change_digest(&session),
    );
    let login = session.logins().expect("logins")[0].id.clone();
    let before = local_digest(&session);

    session.record_item_use(login).expect("recorded use");

    assert_ne!(local_digest(&session), before);
    let status = service.sync_now(Arc::clone(&session)).expect("sync");
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&server), 0);
}

#[test]
fn a_full_digest_stored_by_the_previous_android_build_is_upgraded_in_place() {
    let world = RoutineWorld::new();
    let (session, _directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(snapshot_posts(&server), 0);
    assert_eq!(
        state_of(&service).payload_digest,
        change_digest(&payload).expect("change digest")
    );
}

#[test]
fn a_real_edit_after_the_digest_upgrade_still_uploads() {
    let world = RoutineWorld::new();
    let (session, _directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    service.sync_now(Arc::clone(&session)).expect("first sync");
    session
        .with_core(|core| {
            let mut changed = core.open_payload()?.clone();
            changed.vault_name = "Fictional local edit".to_string();
            core.commit(changed)
        })
        .expect("edit");

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(snapshot_posts(&server), 1);
}

#[test]
fn a_snapshot_this_core_cannot_read_is_refused_and_changes_nothing() {
    let world = RoutineWorld::new();
    let (session, directory) = local_session();
    let payload = session
        .with_core(|core| Ok(core.open_payload()?.clone()))
        .expect("payload");
    world.lock().expect("world").add_payload(&payload);
    world
        .lock()
        .expect("world")
        .add_bytes(br#"{"vaultName":["a newer Sesame shape"],"revision":"two"}"#);
    let (service, server, _protector) = routine(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    install_state(
        &service,
        &world.lock().expect("world"),
        local_change_digest(&session),
    );
    let vault = directory.path("vault.sesame");
    let before = std::fs::read(&vault).expect("vault");
    let modified = std::fs::metadata(&vault)
        .and_then(|meta| meta.modified())
        .expect("mtime");

    let status = service.sync_now(Arc::clone(&session)).expect("sync");

    assert_eq!(status.outcome, SyncOutcome::IncompatibleVersion);
    assert_eq!(std::fs::read(&vault).expect("vault"), before);
    assert_eq!(
        std::fs::metadata(&vault)
            .and_then(|meta| meta.modified())
            .expect("mtime"),
        modified
    );
    assert_eq!(state_of(&service).head_revision(), 1);
    assert_eq!(snapshot_posts(&server), 0);
    assert!(!vault.with_extension("sesame.prev").exists());
    assert_eq!(
        session.vault_name().expect("name"),
        crate::fixtures::FIXTURE_VAULT_NAME
    );
    let refused = service.sync_resolve_conflict(
        Arc::clone(&session),
        crate::sync::SyncConflictChoice::OtherDevice,
    );
    assert!(matches!(refused, Err(SyncFailure::Incompatible)));
    assert_eq!(std::fs::read(&vault).expect("vault"), before);
}
