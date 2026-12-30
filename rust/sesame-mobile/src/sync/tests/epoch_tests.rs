use super::*;
use crate::sync::SyncConflictChoice;

const SIGNED_PATHS: [&str; 4] = [
    "/v1/sync/snapshots",
    "/v1/sync/checkpoints",
    "/v1/sync/devices/remove",
    "/v1/sync/activate",
];

struct Survivor {
    prepared: Prepared,
    server: Arc<FakeServer>,
}

fn survivor() -> Survivor {
    let world = KeyWorld::new();
    let (service, server, _protector) = key_service(&world);
    service
        .link_official("a".repeat(32), "Android phone".to_string())
        .expect("linked");
    let (session, directory) = local_session();
    install_state(
        &service,
        &world.lock().expect("world"),
        local_digest(&session),
    );
    Survivor {
        prepared: Prepared {
            world,
            service,
            session,
            directory,
        },
        server,
    }
}

impl Survivor {
    fn world(&self) -> std::sync::MutexGuard<'_, KeyWorld> {
        self.prepared.world.lock().expect("world")
    }

    fn sync(&self) -> crate::sync::SyncRunStatus {
        self.prepared
            .service
            .sync_now(Arc::clone(&self.prepared.session))
            .expect("sync")
    }

    fn take_key(&self) -> Result<crate::sync::SyncTakeKeyResult, SyncFailure> {
        self.prepared.service.sync_take_new_key(
            Arc::clone(&self.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
    }

    fn leave(&self) -> Result<bool, SyncFailure> {
        self.prepared.service.leave(
            Arc::clone(&self.prepared.session),
            PASSWORD.as_bytes().to_vec(),
        )
    }

    fn resolve(&self, keep: SyncConflictChoice) -> Result<(), SyncFailure> {
        self.prepared
            .service
            .sync_resolve_conflict(Arc::clone(&self.prepared.session), keep)
            .map(|_| ())
    }

    fn signed_posts(&self) -> Vec<String> {
        self.server
            .requests()
            .iter()
            .filter(|request| request.method == "POST")
            .map(|request| request.endpoint().to_string())
            .filter(|endpoint| SIGNED_PATHS.contains(&endpoint.as_str()))
            .collect()
    }

    fn fetched(&self, path: &str) -> usize {
        self.server
            .requests()
            .iter()
            .filter(|request| request.method == "GET" && request.endpoint() == path)
            .count()
    }

    fn local_files(&self) -> (SyncState, Vec<(String, Vec<u8>)>, bool) {
        (
            state_of(&self.prepared.service),
            vault_folder(&self.prepared.directory),
            journal_pending(&self.prepared.service),
        )
    }

    fn vault_name(&self) -> String {
        self.prepared.session.vault_name().expect("name")
    }

    fn connected(&self) -> (crate::sync::http::Call, DeviceIdentity) {
        let inner = inner(&self.prepared.service);
        let client = crate::sync::link::connect(inner).expect("client");
        let identity = crate::sync::sealing::checked_identity(
            inner,
            &session_key(&self.prepared.session),
            &state_of(&self.prepared.service),
        )
        .expect("identity")
        .expect("identity present");
        (client, identity)
    }
}

const REMOVAL_INDEX: usize = 4;
const BEFORE_THE_REMOVAL: usize = REMOVAL_INDEX - 1;

fn signed_after_newest(
    world: &KeyWorld,
    signer: &DeviceIdentity,
    known_entries: usize,
    key: &[u8; 32],
    name: &str,
) -> (Header, String) {
    let list = DeviceList::verify(&world.entries[..known_entries]).expect("list");
    let mut payload = fixture_payload();
    payload.vault_name = name.to_string();
    let plan = plan_header(&signer.device_id, &list, Some(world.newest().0)).expect("plan");
    let serialized = serialize_payload(&payload).expect("serialize");
    let blob = encrypt_bytes(key, &serialized, &plan.aad()).expect("encrypt");
    let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("nonce");
    let ciphertext = URL_SAFE_NO_PAD
        .decode(&blob.ciphertext)
        .expect("ciphertext");
    (
        build_header(signer, &plan, &nonce, &ciphertext),
        blob.ciphertext,
    )
}

fn serve_from_the_removed_device(world: &mut KeyWorld) {
    let old_key = world.old_key;
    let signed = signed_after_newest(
        world,
        &world.removed,
        BEFORE_THE_REMOVAL,
        &old_key,
        "Fictional edit by the removed tablet",
    );
    world.later.push(signed);
}

fn serve_from_the_laptop_before_the_removal(world: &mut KeyWorld) {
    let old_key = world.old_key;
    let signed = signed_after_newest(
        world,
        &world.creator,
        BEFORE_THE_REMOVAL,
        &old_key,
        "Fictional edit before the removal",
    );
    world.later.push(signed);
}

fn serve_from_the_laptop_under_the_new_key(world: &mut KeyWorld) {
    let entries = world.entries.len();
    let signed = signed_after_newest(
        world,
        &world.creator,
        entries,
        &NEW_KEY,
        "Fictional edit under the new key",
    );
    world.later.push(signed);
}

#[test]
fn a_survivor_on_the_old_key_sends_and_applies_nothing_when_the_server_says_it_took_the_new_key() {
    let survivor = survivor();
    survivor.world().reported_activated = Some(2);
    rename(&survivor.prepared.session, "Fictional edit on the phone");
    let before = survivor.local_files();

    let upload = survivor.sync();
    serve_from_the_removed_device(&mut survivor.world());
    let download = survivor.sync();
    let kept_mine = survivor.resolve(SyncConflictChoice::ThisDevice);
    let kept_theirs = survivor.resolve(SyncConflictChoice::OtherDevice);
    let details = survivor
        .prepared
        .service
        .sync_conflict_details(Arc::clone(&survivor.prepared.session));

    assert_eq!(upload.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(download.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(download.revision, 1);
    assert!(kept_mine.is_err());
    assert!(kept_theirs.is_err());
    assert!(details.is_err());
    assert_eq!(survivor.signed_posts(), Vec::<String>::new());
    assert!(survivor.local_files() == before);
    assert_eq!(survivor.vault_name(), "Fictional edit on the phone");
}

#[test]
fn a_false_vault_epoch_does_not_let_a_survivor_on_the_old_key_upload_or_leave() {
    let survivor = survivor();
    {
        let mut world = survivor.world();
        world.reported_activated = Some(1);
        world.reported_vault_epoch = Some(1);
    }
    rename(&survivor.prepared.session, "Fictional edit on the phone");
    let before = survivor.local_files();

    let upload = survivor.sync();
    let left = survivor.leave();

    assert_eq!(upload.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(left, Err(SyncFailure::ServerRefused));
    assert_eq!(survivor.signed_posts(), Vec::<String>::new());
    assert!(survivor.local_files() == before);
}

#[test]
fn a_survivor_on_the_old_key_seals_no_new_key_when_it_leaves() {
    let survivor = survivor();
    survivor.world().reported_activated = Some(2);
    let before = survivor.local_files();

    assert_eq!(survivor.leave(), Err(SyncFailure::ServerRefused));
    assert_eq!(survivor.signed_posts(), Vec::<String>::new());
    assert!(survivor.local_files() == before);
}

#[test]
fn a_checkpoint_is_signed_only_once_this_phone_holds_the_verified_epoch() {
    let survivor = survivor();
    let (client, identity) = survivor.connected();
    let inner = inner(&survivor.prepared.service);
    let mut stale = state_of(&survivor.prepared.service);

    assert!(!crate::sync::transfer::post_checkpoint(
        inner, &client, &identity, &mut stale
    ));
    assert_eq!(survivor.signed_posts(), Vec::<String>::new());

    let mut current = stale.clone();
    current.activated_epoch = 2;
    assert!(crate::sync::transfer::post_checkpoint(
        inner,
        &client,
        &identity,
        &mut current
    ));
    assert_eq!(survivor.signed_posts(), vec!["/v1/sync/checkpoints"]);
}

#[test]
fn a_survivor_on_the_old_key_leaves_no_evidence_checkpoint() {
    let survivor = survivor();
    survivor.world().reported_activated = Some(2);
    let (client, identity) = survivor.connected();
    let inner = inner(&survivor.prepared.service);

    crate::sync::transfer::leave_evidence(inner, &client, &identity);
    assert_eq!(survivor.signed_posts(), Vec::<String>::new());

    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let (client, identity) = survivor.connected();
    let posted = survivor.signed_posts().len();
    crate::sync::transfer::leave_evidence(inner, &client, &identity);
    assert_eq!(survivor.signed_posts().len(), posted + 1);
}

#[test]
fn a_phone_that_holds_the_current_key_syncs_when_the_server_says_it_does_not() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    survivor.world().reported_activated = Some(1);
    survivor.world().reported_vault_epoch = Some(1);
    let requests = survivor.server.requests().len();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(status.vault_epoch, 2);
    assert_eq!(
        snapshots_sealed_with(&survivor.server, requests, &NEW_KEY),
        vec![true]
    );
}

#[test]
fn taking_the_new_key_decides_from_the_epoch_this_phone_stored() {
    let survivor = survivor();
    survivor.world().reported_activated = Some(2);

    let taken = survivor.take_key().expect("took key");
    assert_eq!(taken.vault_epoch, 2);
    assert_eq!(session_key(&survivor.prepared.session), NEW_KEY);
    assert_eq!(state_of(&survivor.prepared.service).activated_epoch, 2);
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let packages = survivor.fetched("/v1/sync/key-package");
    let posts = survivor.signed_posts();
    survivor.world().reported_activated = Some(1);
    let vault_before = vault_folder(&survivor.prepared.directory);

    assert_eq!(survivor.take_key().err(), Some(SyncFailure::ServerRefused));
    assert_eq!(survivor.fetched("/v1/sync/key-package"), packages);
    assert_eq!(survivor.signed_posts(), posts);
    assert!(vault_folder(&survivor.prepared.directory) == vault_before);
    assert_eq!(session_key(&survivor.prepared.session), NEW_KEY);
}

#[test]
fn a_key_change_cut_after_the_vault_was_rewritten_sends_nothing_until_it_finishes_from_the_journal()
{
    let run = cut_off_after_the_vault_was_rewritten();
    let survivor = Survivor {
        prepared: run.prepared,
        server: run.server,
    };
    assert_eq!(state_of(&survivor.prepared.service).activated_epoch, 1);
    rename(&survivor.prepared.session, "Fictional edit during the cut");
    let posts = survivor.signed_posts();
    let packages = survivor.fetched("/v1/sync/key-package");

    let upload = survivor.sync();
    let left = survivor.leave();
    let kept_mine = survivor.resolve(SyncConflictChoice::ThisDevice);

    assert_ne!(upload.outcome, SyncOutcome::Pushed);
    assert!(left.is_err());
    assert!(kept_mine.is_err());
    assert_eq!(survivor.signed_posts(), posts);
    assert_eq!(state_of(&survivor.prepared.service).activated_epoch, 1);

    survivor.take_key().expect("finished from the journal");
    assert_eq!(survivor.fetched("/v1/sync/key-package"), packages);
    assert_eq!(state_of(&survivor.prepared.service).activated_epoch, 2);
}

#[test]
fn a_survivor_on_the_new_key_publishes_over_a_header_the_removed_device_signed_without_opening_it()
{
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let name = survivor.vault_name();
    serve_from_the_removed_device(&mut survivor.world());
    let removed = survivor.world().newest().0.clone();
    let requests = survivor.server.requests().len();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(status.revision, removed.revision + 1);
    assert_eq!(survivor.vault_name(), name);
    let head = state_of(&survivor.prepared.service)
        .head
        .expect("published head");
    assert_eq!(head.previous_digest, removed.digest());
    assert_eq!(head.vault_epoch, 2);
    assert_eq!(
        snapshots_sealed_with(&survivor.server, requests, &NEW_KEY),
        vec![true]
    );
    let world = survivor.world();
    assert_eq!(head.device_id, world.phone.device_id);
    assert_eq!(world.newest().0, &head);
}

#[test]
fn a_publish_over_a_header_the_removed_device_signed_that_failed_is_sent_again_on_the_next_run() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_removed_device(&mut survivor.world());
    let removed = survivor.world().newest().0.clone();
    let mut state = state_of(&survivor.prepared.service);
    let (staged, _) = {
        let world = survivor.world();
        signed_after_newest(
            &world,
            &world.phone,
            world.entries.len(),
            &NEW_KEY,
            "Fictional upload whose answer was lost",
        )
    };
    state.pending_upload = Some(sesame_sync::state::PendingUpload {
        header: staged,
        payload_digest: state.payload_digest.clone(),
    });
    crate::sync::transfer::save_state(inner(&survivor.prepared.service), &state)
        .unwrap_or_else(|_| panic!("state saved"));

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(status.revision, removed.revision + 1);
    assert!(state_of(&survivor.prepared.service)
        .pending_upload
        .is_none());
}

#[test]
fn a_version_from_before_the_removal_waits_and_the_next_one_under_the_new_key_is_downloaded() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_laptop_before_the_removal(&mut survivor.world());

    let waiting = survivor.sync();
    assert_eq!(waiting.outcome, SyncOutcome::WaitingForNewKey);
    assert_eq!(state_of(&survivor.prepared.service).head_revision(), 1);

    serve_from_the_laptop_under_the_new_key(&mut survivor.world());
    let pulled = survivor.sync();

    assert_eq!(pulled.outcome, SyncOutcome::Pulled);
    assert_eq!(pulled.revision, 3);
    assert_eq!(survivor.vault_name(), "Fictional edit under the new key");
}

#[test]
fn a_phone_with_no_head_takes_no_newest_header_under_an_older_key() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_laptop_before_the_removal(&mut survivor.world());
    let mut state = state_of(&survivor.prepared.service);
    state.head = None;
    crate::sync::transfer::save_state(inner(&survivor.prepared.service), &state)
        .unwrap_or_else(|_| panic!("state saved"));
    let name = survivor.vault_name();
    let posts = survivor.signed_posts();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::WaitingForNewKey);
    assert!(state_of(&survivor.prepared.service).head.is_none());
    assert_eq!(survivor.vault_name(), name);
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn this_phones_own_upload_under_the_old_key_lands_and_is_published_again_under_the_new_key() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let own = {
        let mut world = survivor.world();
        let old_key = world.old_key;
        let signed = signed_after_newest(
            &world,
            &world.phone,
            BEFORE_THE_REMOVAL,
            &old_key,
            "Fictional upload that landed before the key change",
        );
        world.later.push(signed.clone());
        signed.0
    };
    let mut state = state_of(&survivor.prepared.service);
    state.pending_upload = Some(sesame_sync::state::PendingUpload {
        header: own.clone(),
        payload_digest: state.payload_digest.clone(),
    });
    crate::sync::transfer::save_state(inner(&survivor.prepared.service), &state)
        .unwrap_or_else(|_| panic!("state saved"));

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    let head = state_of(&survivor.prepared.service)
        .head
        .expect("republished head");
    assert_eq!(head.previous_digest, own.digest());
    assert_eq!(head.vault_epoch, 2);
}

#[test]
fn a_phone_with_no_head_waits_instead_of_publishing_over_a_header_the_removed_device_signed() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_removed_device(&mut survivor.world());
    let mut state = state_of(&survivor.prepared.service);
    state.head = None;
    crate::sync::transfer::save_state(inner(&survivor.prepared.service), &state)
        .unwrap_or_else(|_| panic!("state saved"));
    let posts = survivor.signed_posts();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::WaitingForNewKey);
    assert!(state_of(&survivor.prepared.service).head.is_none());
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn a_version_a_member_wrote_before_the_removal_keeps_the_phone_waiting_over_a_removed_device_header(
) {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let name = survivor.vault_name();
    serve_from_the_laptop_before_the_removal(&mut survivor.world());
    serve_from_the_removed_device(&mut survivor.world());
    let posts = survivor.signed_posts();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::WaitingForNewKey);
    assert_eq!(survivor.vault_name(), name);
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn a_removal_shown_only_after_a_pending_upload_settles_still_stops_a_phone_on_the_old_key() {
    let survivor = survivor();
    let name = survivor.vault_name();
    serve_from_the_removed_device(&mut survivor.world());
    let pending = {
        let world = survivor.world();
        signed_after_newest(
            &world,
            &world.phone,
            BEFORE_THE_REMOVAL,
            &world.old_key,
            "Fictional upload whose answer was lost",
        )
        .0
    };
    let mut state = state_of(&survivor.prepared.service);
    state.entries.truncate(BEFORE_THE_REMOVAL);
    {
        let world = survivor.world();
        let adapter =
            ProtectionAdapter::new(Arc::clone(&inner(&survivor.prepared.service).protector));
        sesame_sync::identity::pin_list(
            &files::identity_path(&inner(&survivor.prepared.service).dir),
            &adapter,
            &world.old_key,
            &DeviceList::verify(&state.entries).expect("list before the removal"),
        )
        .expect("pinned");
    }
    state.pending_upload = Some(sesame_sync::state::PendingUpload {
        header: pending,
        payload_digest: state.payload_digest.clone(),
    });
    crate::sync::transfer::save_state(inner(&survivor.prepared.service), &state)
        .unwrap_or_else(|_| panic!("state saved"));
    survivor.world().hide_entries_from_once = Some(REMOVAL_INDEX as u64);
    let posts = survivor.signed_posts();

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(survivor.vault_name(), name);
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn an_upload_from_a_phone_on_the_old_key_is_refused_before_it_is_sealed() {
    let survivor = survivor();
    let (client, identity) = survivor.connected();
    let mut state = state_of(&survivor.prepared.service);
    let refreshed = crate::sync::transfer::refresh_history(&client, &state)
        .unwrap_or_else(|_| panic!("refreshed"));
    let posts = survivor.signed_posts();
    let previous = state.head.clone();

    let refused = crate::sync::transfer::upload(
        inner(&survivor.prepared.service),
        &client,
        &identity,
        &survivor.prepared.session,
        &mut state,
        &refreshed,
        crate::sync::transfer::UploadBase {
            previous: previous.as_ref(),
            expected_digest: None,
        },
    );

    assert!(matches!(
        refused,
        Err(crate::sync::transfer::RunError::NotActivated(_))
    ));
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn a_phone_that_loses_the_race_to_publish_over_waits_instead_of_showing_a_refusal() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_removed_device(&mut survivor.world());
    survivor.world().conflict_next_upload = true;

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::WaitingForNewKey);
}

#[test]
fn a_replayed_upload_this_phone_signed_under_the_old_key_is_written_over_without_being_opened() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let name = survivor.vault_name();
    let replayed = {
        let mut world = survivor.world();
        let old_key = world.old_key;
        let signed = signed_after_newest(
            &world,
            &world.phone,
            BEFORE_THE_REMOVAL,
            &old_key,
            "Fictional upload the service replays",
        );
        world.later.push(signed.clone());
        signed.0
    };

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pushed);
    assert_eq!(survivor.vault_name(), name);
    let head = state_of(&survivor.prepared.service)
        .head
        .expect("published head");
    assert_eq!(head.previous_digest, replayed.digest());
    assert_eq!(head.vault_epoch, 2);
}

fn a_winner_under_the_new_key(world: &KeyWorld) -> (Header, String) {
    let entries = world.entries.len();
    signed_after_newest(
        world,
        &world.creator,
        entries,
        &NEW_KEY,
        "Fictional edit that won the race",
    )
}

#[test]
fn a_phone_that_loses_the_race_to_publish_over_downloads_the_winner() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_removed_device(&mut survivor.world());
    let winner = {
        let mut world = survivor.world();
        let winner = a_winner_under_the_new_key(&world);
        world.winner_next_upload = Some(winner.clone());
        winner.0
    };

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(survivor.vault_name(), "Fictional edit that won the race");
    assert_eq!(
        state_of(&survivor.prepared.service).head.expect("head"),
        winner
    );
}

#[test]
fn a_phone_that_loses_the_race_to_publish_again_downloads_the_winner() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let winner = {
        let mut world = survivor.world();
        let winner = a_winner_under_the_new_key(&world);
        world.winner_next_upload = Some(winner.clone());
        winner.0
    };

    let status = survivor.sync();

    assert_eq!(status.outcome, SyncOutcome::Pulled);
    assert_eq!(survivor.vault_name(), "Fictional edit that won the race");
    assert_eq!(
        state_of(&survivor.prepared.service).head.expect("head"),
        winner
    );
}

#[test]
fn a_phone_uploads_nothing_under_the_new_key_until_the_new_kit_is_confirmed() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    let posts = survivor.signed_posts();

    let waiting = survivor.sync();
    let sent_while_waiting = survivor.signed_posts();
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    let published = survivor.sync();

    assert_eq!(waiting.outcome, SyncOutcome::UpToDate);
    assert_eq!(
        sent_while_waiting
            .iter()
            .filter(|path| path.as_str() == "/v1/sync/snapshots")
            .count(),
        posts
            .iter()
            .filter(|path| path.as_str() == "/v1/sync/snapshots")
            .count()
    );
    assert_eq!(published.outcome, SyncOutcome::Pushed);
    assert_eq!(
        state_of(&survivor.prepared.service)
            .head
            .expect("head")
            .vault_epoch,
        2
    );
}

#[test]
fn a_phone_waiting_on_a_member_header_under_the_old_key_can_still_leave() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    serve_from_the_laptop_before_the_removal(&mut survivor.world());
    assert_eq!(survivor.sync().outcome, SyncOutcome::WaitingForNewKey);

    let left = survivor.leave();

    assert!(left.is_ok(), "{left:?}");
    assert!(survivor
        .signed_posts()
        .contains(&"/v1/sync/devices/remove".to_string()));
}

#[test]
fn keeping_this_phone_in_a_conflict_waits_until_the_new_kit_is_confirmed() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    let posts = survivor.signed_posts();

    let resolved = survivor.resolve(SyncConflictChoice::ThisDevice);

    assert_eq!(resolved, Err(SyncFailure::KeyChangeUnfinished));
    assert_eq!(survivor.signed_posts(), posts);
}

#[test]
fn an_edit_on_the_phone_that_loses_a_race_is_kept_and_shown_as_a_conflict() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    rename(&survivor.prepared.session, "Fictional edit on the phone");
    {
        let mut world = survivor.world();
        let winner = a_winner_under_the_new_key(&world);
        world.winner_next_upload = Some(winner);
    }

    let lost = survivor.sync();

    assert_eq!(lost.outcome, SyncOutcome::Conflict);
    assert_eq!(survivor.vault_name(), "Fictional edit on the phone");
}

#[test]
fn a_refused_republish_with_nothing_newer_waits_for_the_next_run() {
    let survivor = survivor();
    survivor.take_key().expect("took key");
    confirm_kit(&survivor.prepared.service, &survivor.prepared.session);
    survivor.world().conflict_next_upload = true;

    let refused = survivor.sync();
    let published = survivor.sync();

    assert_eq!(refused.outcome, SyncOutcome::UpToDate);
    assert_eq!(published.outcome, SyncOutcome::Pushed);
}

#[test]
fn a_removed_device_cannot_confirm_the_history_or_raise_an_alarm() {
    let survivor = survivor();
    survivor.take_key().expect("new key");
    survivor
        .prepared
        .service
        .sync_acknowledge_recovery_kit(Arc::clone(&survivor.prepared.session))
        .expect("kit written down");
    assert_eq!(survivor.sync().outcome, SyncOutcome::Pushed);
    let (honest, false_claim) = {
        let world = survivor.world();
        let list = DeviceList::verify(&world.entries[..BEFORE_THE_REMOVAL]).expect("list");
        let honest = sesame_sync::checkpoint::Checkpoint::observe(
            &list,
            Some(world.newest().0),
            &world.removed.device_id,
            sesame_core::unix_timestamp(),
        );
        let mut false_claim = honest.clone();
        false_claim.device_list_digest = world.newest().0.digest();
        (
            world.removed.sign_checkpoint(honest),
            world.removed.sign_checkpoint(false_claim),
        )
    };

    survivor.world().checkpoints = vec![honest];
    let status = survivor.sync();
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(status.peer_confirmed_at, None);

    survivor.world().checkpoints = vec![false_claim];
    let status = survivor.sync();
    assert_eq!(status.outcome, SyncOutcome::UpToDate);
    assert_eq!(status.alarm, None);
}
