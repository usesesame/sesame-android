use super::*;

const DEPARTED_KEY: [u8; 32] = NEW_KEY;
const WINNING_KEY: [u8; 32] = [6u8; 32];

#[derive(Clone, Copy, PartialEq, Eq)]
enum Rotation {
    Accepted,
    AnswerLost,
    NeverArrived,
    Refused,
    AnotherDeviceWon,
}

struct Survivor {
    prepared: Prepared,
    server: Arc<FakeServer>,
    protector: Arc<FakeProtector>,
    rotation: Arc<Mutex<Rotation>>,
}

fn let_the_tablet_leave(world: &mut KeyWorld) {
    world.entries.pop().expect("the removal");
    let list = DeviceList::verify(&world.entries).expect("list");
    let entry = remove_entry(&world.removed, &list, &world.removed.device_id).expect("leave");
    world.package = package_to_the_phone(world, &world.removed, &entry, &DEPARTED_KEY);
    world.entries.push(entry);
}

fn package_to_the_phone(
    world: &KeyWorld,
    sender: &DeviceIdentity,
    entry: &DeviceListEntry,
    key: &[u8; 32],
) -> KeyPackageV3 {
    let sealed = sesame_sync::keys::seal_for_recipient(
        key,
        &world.phone.package_public_key(),
        &world.vault_id,
        entry.epoch_after,
    )
    .expect("package");
    sender.sign_key_package(KeyPackageV3 {
        vault_id: world.vault_id.clone(),
        sender_device_id: sender.device_id.clone(),
        recipient_device_id: world.phone.device_id.clone(),
        vault_epoch: entry.epoch_after,
        entry_digest: entry.digest(),
        ciphertext: URL_SAFE_NO_PAD.encode(sealed),
        signature: String::new(),
    })
}

fn let_the_laptop_replace_the_key(world: &mut KeyWorld) {
    let list = DeviceList::verify(&world.entries).expect("list");
    let entry = sesame_sync::engine::rotate_entry(&world.creator, &list).expect("rotation");
    world.package = package_to_the_phone(world, &world.creator, &entry, &WINNING_KEY);
    world.entries.push(entry);
    world.activated = false;
}

fn after_the_tablet_left(rotation: Rotation) -> Survivor {
    let world = KeyWorld::new();
    let_the_tablet_leave(&mut world.lock().expect("world"));
    let keys = world.lock().expect("world").keys.clone();
    let rotation = Arc::new(Mutex::new(rotation));
    let server = FakeServer::new({
        let world = Arc::clone(&world);
        let rotation = Arc::clone(&rotation);
        move |request| {
            let mut world = world.lock().expect("world");
            if request.endpoint() != "/v1/sync/devices/rotate" {
                return world.handle(request);
            }
            let unavailable = FakeReply::json(503, json!({"error":{"code":"sync_unavailable"}}));
            match *rotation.lock().expect("rotation") {
                Rotation::Accepted => world.handle(request),
                Rotation::AnswerLost => {
                    world.handle(request);
                    unavailable
                }
                Rotation::NeverArrived => unavailable,
                Rotation::Refused => FakeReply::json(400, json!({"error":{"code":"sync_invalid"}})),
                Rotation::AnotherDeviceWon => {
                    let_the_laptop_replace_the_key(&mut world);
                    FakeReply::json(409, json!({"error":{"code":"sync_conflict"}}))
                }
            }
        }
    });
    let protector = FakeProtector::new();
    let service = service(
        Arc::clone(&server),
        Arc::clone(&protector),
        RecordingPause::new(),
        &keys,
    );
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
        protector,
        rotation,
    }
}

fn already_on_the_departed_key(rotation: Rotation) -> Survivor {
    let survivor = after_the_tablet_left(rotation);
    let old_key = session_key(&survivor.prepared.session);
    let kit = sesame_core::generate_recovery_kit().expect("kit");
    let recovery =
        crate::sync::join::recovery_for(&DEPARTED_KEY, &kit).unwrap_or_else(|_| panic!("recovery"));
    let sync = inner(&survivor.prepared.service);
    crate::sync::sealing::add_identity_seal(sync, &old_key, &DEPARTED_KEY).expect("seal");
    let digest = survivor
        .prepared
        .session
        .with_core(|core| {
            let payload = core.open_payload()?.clone();
            let digest = crate::sync::transfer::digest_after_commit(&payload)
                .map_err(|_| crate::error::MobileError::Internal)?;
            let epoch = core.sync_epoch();
            crate::sync::join::install_adopted_vault(
                core.vault_mut_for_sync()?,
                &DEPARTED_KEY,
                payload,
                PASSWORD,
                recovery,
            )?;
            core.finish_sync_adoption(epoch)?;
            Ok(digest)
        })
        .expect("the departed key");
    crate::sync::sealing::keep_identity_seal(sync, &DEPARTED_KEY);
    crate::sync::key_check::record(sync, &survivor.world().vault_id, 2, &DEPARTED_KEY)
        .expect("key check");
    let mut state = state_of(&survivor.prepared.service);
    state.activated_epoch = 2;
    state.payload_digest = digest;
    crate::sync::transfer::save_state(sync, &state).unwrap_or_else(|_| panic!("state saved"));
    survivor.world().activated = true;
    survivor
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

    fn take_key_with(&self, password: &str) -> Result<crate::sync::SyncTakeKeyResult, SyncFailure> {
        self.prepared.service.sync_take_new_key(
            Arc::clone(&self.prepared.session),
            password.as_bytes().to_vec(),
        )
    }

    fn take_key(&self) -> Result<crate::sync::SyncTakeKeyResult, SyncFailure> {
        self.take_key_with(PASSWORD)
    }

    fn confirm_kit(&self) {
        confirm_kit(&self.prepared.service, &self.prepared.session);
    }

    fn key(&self) -> [u8; 32] {
        session_key(&self.prepared.session)
    }

    fn head_epoch(&self) -> u64 {
        state_of(&self.prepared.service)
            .head
            .expect("head")
            .vault_epoch
    }

    fn posts_to(&self, path: &str) -> usize {
        self.server
            .requests()
            .iter()
            .filter(|request| request.method == "POST" && request.endpoint() == path)
            .count()
    }

    fn answers(&self, rotation: Rotation) {
        *self.rotation.lock().expect("rotation") = rotation;
    }

    fn holds_a_key_nobody_who_left_knows(&self) {
        let old_key = self.world().old_key;
        assert!(![old_key, DEPARTED_KEY].contains(&self.key()));
        assert_eq!(state_of(&self.prepared.service).activated_epoch, 3);
    }

    fn publishes_under_its_own_key(&self) {
        let requests = self.server.requests().len();
        assert_eq!(self.sync().outcome, SyncOutcome::Pushed);
        assert_eq!(self.head_epoch(), 3);
        assert_eq!(
            snapshots_sealed_with(&self.server, requests, &self.key()),
            vec![true]
        );
    }

    fn laptop_saves_under_the_departed_key(&self, name: &str) {
        let mut world = self.world();
        let list = DeviceList::verify(&world.entries).expect("list");
        let mut payload = fixture_payload();
        payload.vault_name = name.to_string();
        let plan =
            plan_header(&world.creator.device_id, &list, Some(world.newest().0)).expect("plan");
        let serialized = serialize_payload(&payload).expect("serialize");
        let blob = encrypt_bytes(&DEPARTED_KEY, &serialized, &plan.aad()).expect("encrypt");
        let nonce = URL_SAFE_NO_PAD.decode(&blob.nonce).expect("nonce");
        let ciphertext = URL_SAFE_NO_PAD
            .decode(&blob.ciphertext)
            .expect("ciphertext");
        let header = build_header(&world.creator, &plan, &nonce, &ciphertext);
        world.later.push((header, blob.ciphertext));
    }

    fn vault_name(&self) -> String {
        self.prepared.session.vault_name().expect("name")
    }
}

#[test]
fn a_phone_on_a_departed_devices_key_exchanges_nothing_and_asks_for_a_new_key() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    survivor.laptop_saves_under_the_departed_key("Fictional edit on the laptop");

    let download = survivor.sync();
    rename(&survivor.prepared.session, "Fictional edit on the phone");
    let upload = survivor.sync();
    let sync = inner(&survivor.prepared.service);
    let client = crate::sync::link::connect(sync).expect("client");
    let state = state_of(&survivor.prepared.service);
    let identity = crate::sync::sealing::checked_identity(sync, &DEPARTED_KEY, &state)
        .expect("identity")
        .expect("identity present");
    crate::sync::transfer::leave_evidence(sync, &client, &identity);

    assert_eq!(download.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(upload.outcome, SyncOutcome::NeedsNewKey);
    assert_eq!(survivor.vault_name(), "Fictional edit on the phone");
    assert_eq!(survivor.posts_to("/v1/sync/snapshots"), 0);
    assert_eq!(survivor.posts_to("/v1/sync/checkpoints"), 0);
}

#[test]
fn only_devices_still_in_sync_get_the_key_that_replaces_a_departed_one() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);

    let taken = survivor.take_key().expect("replaced");

    survivor.holds_a_key_nobody_who_left_knows();
    assert_eq!(
        kit_opens(&survivor.prepared.directory, &taken.recovery_kit),
        survivor.key()
    );
    {
        let world = survivor.world();
        let [package] = world.rotated_packages.as_slice() else {
            panic!("one package for the laptop");
        };
        assert_eq!(package.recipient_device_id, world.creator.device_id);
        package
            .verify(&URL_SAFE_NO_PAD.encode(world.phone.signing_public_key()))
            .expect("signed by the phone");
        let sealed = URL_SAFE_NO_PAD
            .decode(&package.ciphertext)
            .expect("ciphertext");
        let opened = world
            .creator
            .open_key_package(&sealed, &world.vault_id, 3)
            .expect("the laptop opens it");
        assert_eq!(opened.as_slice(), survivor.key());
    }
    survivor.confirm_kit();
    survivor.publishes_under_its_own_key();
    assert_eq!(survivor.sync().outcome, SyncOutcome::UpToDate);
}

#[test]
fn a_departed_devices_key_is_replaced_without_ever_being_opened() {
    let survivor = after_the_tablet_left(Rotation::Accepted);
    {
        let mut world = survivor.world();
        world.package.ciphertext = URL_SAFE_NO_PAD.encode([0u8; 80]);
    }

    assert_eq!(survivor.sync().outcome, SyncOutcome::NeedsNewKey);
    survivor.take_key().expect("replaced");

    survivor.holds_a_key_nobody_who_left_knows();
    survivor.confirm_kit();
    survivor.publishes_under_its_own_key();
}

#[test]
fn a_wrong_master_password_replaces_no_key() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    survivor.laptop_saves_under_the_departed_key("Fictional edit on the laptop");
    let before = vault_folder(&survivor.prepared.directory);

    assert_eq!(
        survivor.take_key_with("fictional-wrong-password-9"),
        Err(SyncFailure::InvalidInput)
    );

    assert!(vault_folder(&survivor.prepared.directory) == before);
    assert!(!journal_pending(&survivor.prepared.service));
    assert_eq!(survivor.posts_to("/v1/sync/activate"), 0);
    assert_eq!(survivor.posts_to("/v1/sync/devices/rotate"), 0);
}

#[test]
fn a_replacement_that_never_reached_the_server_leaves_the_vault_alone_and_can_be_made_again() {
    for refusal in [Rotation::NeverArrived, Rotation::Refused] {
        let survivor = already_on_the_departed_key(refusal);
        let before = vault_folder(&survivor.prepared.directory);

        assert!(survivor.take_key().is_err());
        assert!(vault_folder(&survivor.prepared.directory) == before);
        assert_eq!(survivor.key(), DEPARTED_KEY);
        assert_eq!(
            survivor
                .prepared
                .service
                .sync_pending_recovery_kit(Arc::clone(&survivor.prepared.session)),
            Ok(None)
        );
        assert_eq!(survivor.sync().outcome, SyncOutcome::NeedsNewKey);

        survivor.answers(Rotation::Accepted);
        let taken = survivor.take_key().expect("replaced");
        survivor.holds_a_key_nobody_who_left_knows();
        assert_eq!(
            kit_opens(&survivor.prepared.directory, &taken.recovery_kit),
            survivor.key()
        );
    }
}

#[test]
fn a_replacement_whose_answer_was_lost_finishes_with_the_key_the_other_devices_got() {
    let survivor = already_on_the_departed_key(Rotation::AnswerLost);

    assert_eq!(survivor.take_key(), Err(SyncFailure::TryLater));
    assert_eq!(survivor.key(), DEPARTED_KEY);
    assert_eq!(survivor.sync().outcome, SyncOutcome::NeedsNewKey);
    let service = restarted(
        &survivor.prepared.service,
        &survivor.server,
        &survivor.protector,
        &survivor.prepared.world,
    );
    survivor.prepared.session.lock();
    let session = reopen(&survivor.prepared.directory, &service);

    let taken = service
        .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("finished");

    assert_eq!(survivor.posts_to("/v1/sync/devices/rotate"), 1);
    let key = session_key(&session);
    assert_eq!(
        kit_opens(&survivor.prepared.directory, &taken.recovery_kit),
        key
    );
    let world = survivor.world();
    let sealed = URL_SAFE_NO_PAD
        .decode(&world.rotated_packages[0].ciphertext)
        .expect("ciphertext");
    let laptop = world
        .creator
        .open_key_package(&sealed, &world.vault_id, 3)
        .expect("the laptop opens it");
    assert_eq!(laptop.as_slice(), key);
}

#[test]
fn a_replacement_cut_off_after_the_vault_was_rewritten_finishes_with_the_same_kit() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    survivor.protector.fail_after_protecting(3);
    let cut = survivor.take_key();
    assert!(cut.is_err());
    let key = survivor.key();
    assert_ne!(key, DEPARTED_KEY);
    survivor
        .protector
        .invalid
        .store(false, std::sync::atomic::Ordering::SeqCst);
    assert_eq!(survivor.sync().outcome, SyncOutcome::NeedsNewKey);

    let taken = survivor.take_key().expect("finished");

    assert_eq!(survivor.key(), key);
    assert_eq!(
        kit_opens(&survivor.prepared.directory, &taken.recovery_kit),
        key
    );
    assert_eq!(survivor.posts_to("/v1/sync/devices/rotate"), 1);
    survivor.holds_a_key_nobody_who_left_knows();
}

#[test]
fn a_phone_that_loses_the_race_to_replace_the_key_takes_the_winners() {
    let survivor = already_on_the_departed_key(Rotation::AnotherDeviceWon);
    let before = vault_folder(&survivor.prepared.directory);

    assert!(survivor.take_key().is_err());
    assert!(vault_folder(&survivor.prepared.directory) == before);
    assert_eq!(survivor.sync().outcome, SyncOutcome::NeedsNewKey);
    let taken = survivor.take_key().expect("took the winner's key");

    assert_eq!(survivor.key(), WINNING_KEY);
    assert_eq!(
        kit_opens(&survivor.prepared.directory, &taken.recovery_kit),
        WINNING_KEY
    );
    assert_eq!(survivor.posts_to("/v1/sync/devices/rotate"), 1);
}

#[test]
fn a_newer_version_under_a_departed_key_is_downloaded_before_the_key_is_replaced() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    survivor.laptop_saves_under_the_departed_key("Fictional edit on the laptop");

    survivor.take_key().expect("replaced");

    assert_eq!(survivor.vault_name(), "Fictional edit on the laptop");
    survivor.confirm_kit();
    survivor.publishes_under_its_own_key();
}

#[test]
fn an_edit_on_the_phone_outlives_the_replacement_when_the_laptop_saved_a_newer_version() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    survivor.laptop_saves_under_the_departed_key("Fictional edit on the laptop");
    rename(&survivor.prepared.session, "Fictional edit on the phone");

    survivor.take_key().expect("replaced");
    survivor.confirm_kit();
    let status = survivor.sync();

    assert_eq!(survivor.vault_name(), "Fictional edit on the phone");
    assert_eq!(status.outcome, SyncOutcome::WaitingForNewKey);
    assert_eq!(survivor.posts_to("/v1/sync/snapshots"), 0);
}

#[test]
fn a_kit_from_a_replaced_key_is_shown_until_it_is_confirmed() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);
    let taken = survivor.take_key().expect("replaced");
    let service = restarted(
        &survivor.prepared.service,
        &survivor.server,
        &survivor.protector,
        &survivor.prepared.world,
    );
    survivor.prepared.session.lock();
    let session = reopen(&survivor.prepared.directory, &service);

    let shown = service
        .sync_pending_recovery_kit(Arc::clone(&session))
        .expect("pending kit");
    assert_eq!(shown, Some(taken));
    assert_eq!(service.unlink(), Err(SyncFailure::KeyChangeUnfinished));
    assert_eq!(
        service
            .sync_now(Arc::clone(&session))
            .expect("sync")
            .outcome,
        SyncOutcome::UpToDate
    );
    assert_eq!(survivor.posts_to("/v1/sync/snapshots"), 0);

    confirm_kit(&service, &session);
    assert_eq!(
        service
            .sync_now(Arc::clone(&session))
            .expect("sync")
            .outcome,
        SyncOutcome::Pushed
    );
}

#[test]
fn a_phone_on_a_departed_devices_key_can_still_leave() {
    let survivor = already_on_the_departed_key(Rotation::Accepted);

    let left = survivor.prepared.service.leave(
        Arc::clone(&survivor.prepared.session),
        PASSWORD.as_bytes().to_vec(),
    );

    assert_eq!(left, Ok(true));
    assert_eq!(survivor.posts_to("/v1/sync/devices/remove"), 1);
}
