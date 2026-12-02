use std::sync::Arc;

use sesame_sync::identity::DeviceIdentity;
use sesame_sync::DeviceProtector;

use super::fake::{FakeServer, PASSWORD};
use super::link_tests::inner;
use super::transfer_tests::{joined_world, Joined};
use crate::session::VaultSession;
use crate::sync::files;
use crate::sync::protector::ProtectionAdapter;
use crate::sync::{SyncConflictChoice, SyncFailure, SyncOutcome, SyncService};

const OTHER_KEY: [u8; 32] = [3u8; 32];

fn adapter(service: &Arc<SyncService>) -> ProtectionAdapter {
    ProtectionAdapter::new(Arc::clone(&inner(service).protector))
}

fn vault_key(session: &Arc<VaultSession>) -> [u8; 32] {
    *crate::sync::sealing::session_key(session).expect("vault key")
}

fn sync_requests_after(server: &Arc<FakeServer>, before: usize) -> usize {
    server.requests()[before..]
        .iter()
        .filter(|request| request.endpoint().starts_with("/v1/sync/"))
        .count()
}

fn unprotected(service: &Arc<SyncService>, path: &std::path::Path) -> Vec<u8> {
    adapter(service)
        .unprotect(&std::fs::read(path).expect("file"))
        .expect("unprotected")
}

fn contains(haystack: &[u8], needle: &[u8]) -> bool {
    haystack
        .windows(needle.len())
        .any(|window| window == needle)
}

#[test]
fn saved_device_keys_open_only_with_the_vault_key_they_were_sealed_under() {
    let Joined {
        world,
        service,
        session,
        ..
    } = joined_world();
    let path = files::identity_path(&inner(&service).dir);
    let body: serde_json::Value =
        serde_json::from_slice(&std::fs::read(&path).expect("keys")).expect("json");

    assert_eq!(body["version"], 3);
    assert!(DeviceIdentity::load_with(&path, &adapter(&service)).is_err());
    assert!(DeviceIdentity::load_sealed(&path, &adapter(&service), &OTHER_KEY).is_err());
    let opened = DeviceIdentity::load_sealed(&path, &adapter(&service), &vault_key(&session))
        .expect("opens with the vault key");
    let world = world.lock().expect("world");
    assert_eq!(opened.device_id, world.identity.device_id);
    assert_eq!(
        opened.signing_public_key(),
        world.identity.signing_public_key()
    );
}

#[test]
fn keys_sealed_under_another_vault_key_are_refused_kept_and_never_replaced() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let path = files::identity_path(&inner(&service).dir);
    world
        .lock()
        .expect("world")
        .identity
        .save_sealed(&path, &adapter(&service), &OTHER_KEY)
        .expect("sealed under another key");
    let before_bytes = std::fs::read(&path).expect("keys");
    let before = server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("status");

    assert_eq!(status.outcome, SyncOutcome::KeysUnusable);
    assert_eq!(sync_requests_after(&server, before), 0);
    assert_eq!(std::fs::read(&path).expect("keys"), before_bytes);
}

#[test]
fn older_device_keys_are_refused_by_every_sync_call_and_left_as_they_were() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let path = files::identity_path(&inner(&service).dir);
    world
        .lock()
        .expect("world")
        .identity
        .save_with(&path, &adapter(&service))
        .expect("older keys");
    let before_bytes = std::fs::read(&path).expect("keys");
    let before = server.requests().len();

    let status = service.sync_now(Arc::clone(&session)).expect("status");
    assert_eq!(status.outcome, SyncOutcome::KeysUnusable);
    assert!(service
        .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .is_err());
    assert!(service
        .sync_resolve_conflict(Arc::clone(&session), SyncConflictChoice::ThisDevice)
        .is_err());

    assert_eq!(sync_requests_after(&server, before), 0);
    assert_eq!(std::fs::read(&path).expect("keys"), before_bytes);
}

#[test]
fn while_locked_no_sync_call_reads_the_keys_or_sends_a_request() {
    let Joined {
        service,
        server,
        session,
        ..
    } = joined_world();
    session.lock();
    let before = server.requests().len();

    assert_eq!(
        service.sync_now(Arc::clone(&session)).err(),
        Some(SyncFailure::Locked)
    );
    assert_eq!(
        service
            .sync_take_new_key(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
            .err(),
        Some(SyncFailure::Locked)
    );
    assert_eq!(
        service
            .leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
            .err(),
        Some(SyncFailure::Locked)
    );
    assert_eq!(
        service
            .sync_resolve_conflict(Arc::clone(&session), SyncConflictChoice::ThisDevice)
            .err(),
        Some(SyncFailure::Locked)
    );
    assert_eq!(server.requests().len(), before);
}

#[test]
fn the_next_unlock_keeps_only_the_seal_for_the_vault_key_in_use() {
    let Joined {
        service,
        session,
        directory,
        ..
    } = joined_world();
    let current = vault_key(&session);
    let path = files::identity_path(&inner(&service).dir);
    crate::sync::sealing::add_identity_seal(inner(&service), &current, &OTHER_KEY)
        .expect("second seal");
    assert!(DeviceIdentity::load_sealed(&path, &adapter(&service), &OTHER_KEY).is_ok());
    session.lock();

    let reopened = VaultSession::unlock_with_sync(
        directory
            .path("vault.sesame")
            .to_string_lossy()
            .into_owned(),
        PASSWORD.as_bytes().to_vec(),
        Arc::clone(&service),
    )
    .expect("unlocked with Sync");

    assert_eq!(vault_key(&reopened), current);
    assert!(DeviceIdentity::load_sealed(&path, &adapter(&service), &current).is_ok());
    assert!(DeviceIdentity::load_sealed(&path, &adapter(&service), &OTHER_KEY).is_err());
}

#[test]
fn the_join_kit_and_the_previous_key_are_not_readable_with_the_device_protector_alone() {
    let Joined {
        service, session, ..
    } = joined_world();
    let current = vault_key(&session);
    let kit = "FICTIONAL-JOIN-KIT-TEXT-0042";
    crate::sync::join_kit::remember(inner(&service), kit, 1, &[&current]).expect("kit");
    crate::sync::reseal::remember(inner(&service), &OTHER_KEY, &current).expect("previous key");

    let kit_file = unprotected(
        &service,
        &crate::sync::join_kit::join_kit_path(&inner(&service).dir),
    );
    let previous_file = unprotected(
        &service,
        &crate::sync::reseal::reseal_path(&inner(&service).dir),
    );
    let previous_seals: Vec<sesame_sync::seal::Sealed> =
        serde_json::from_slice(&previous_file).expect("seals");

    let kit_body: serde_json::Value = serde_json::from_slice(&kit_file).expect("kit json");
    let kit_seals: Vec<sesame_sync::seal::Sealed> =
        serde_json::from_value(kit_body["seals"].clone()).expect("kit seals");
    assert!(!contains(&kit_file, kit.as_bytes()));
    assert!(kit_seals.iter().all(|sealed| {
        use base64::Engine;
        let raw = base64::engine::general_purpose::URL_SAFE_NO_PAD
            .decode(&sealed.ciphertext)
            .expect("ciphertext");
        !contains(&raw, kit.as_bytes())
    }));
    assert!(!contains(&previous_file, &OTHER_KEY));
    assert!(previous_seals.iter().all(|sealed| {
        use base64::Engine;
        let raw = base64::engine::general_purpose::URL_SAFE_NO_PAD
            .decode(&sealed.ciphertext)
            .expect("ciphertext");
        !contains(&raw, &OTHER_KEY)
    }));
    assert_eq!(
        crate::sync::join_kit::load(inner(&service), &current)
            .map(|(text, _)| text.to_string())
            .as_deref(),
        Some(kit)
    );
    assert!(crate::sync::join_kit::load(inner(&service), &OTHER_KEY).is_none());
}

fn save_state(service: &Arc<SyncService>, state: &sesame_sync::state::SyncState) {
    sesame_sync::state::write_protected_with(
        &files::state_path(&inner(service).dir),
        state,
        &adapter(service),
    )
    .expect("state saved");
}

fn every_action_is_refused_before_the_server(
    service: &Arc<SyncService>,
    server: &Arc<FakeServer>,
    session: &Arc<VaultSession>,
) {
    let before = server.requests().len();
    let status = service.sync_now(Arc::clone(session)).expect("status");
    assert_eq!(status.outcome, SyncOutcome::KeysUnusable);
    assert_eq!(
        service
            .sync_take_new_key(Arc::clone(session), PASSWORD.as_bytes().to_vec())
            .err(),
        Some(SyncFailure::KeysUnusable)
    );
    assert_eq!(
        service
            .sync_resolve_conflict(Arc::clone(session), SyncConflictChoice::ThisDevice)
            .err(),
        Some(SyncFailure::KeysUnusable)
    );
    assert_eq!(sync_requests_after(server, before), 0);
}

#[test]
fn a_device_list_that_another_key_began_is_refused_before_any_request() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let forger = DeviceIdentity::generate().expect("forger");
    let vault_id = world.lock().expect("world").vault_id.clone();
    let mut state = super::transfer_tests::state_of(&service);
    state.entries = vec![sesame_sync::engine::create_entry(
        &forger,
        &vault_id,
        &sesame_sync::engine::seal_label(&OTHER_KEY, &vault_id, &forger.device_id, "Forged")
            .expect("label"),
    )];
    save_state(&service, &state);

    every_action_is_refused_before_the_server(&service, &server, &session);
}

#[test]
fn sealed_keys_with_no_pinned_list_do_not_work_beside_a_finished_join() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    world
        .lock()
        .expect("world")
        .identity
        .save_sealed(
            &files::identity_path(&inner(&service).dir),
            &adapter(&service),
            &vault_key(&session),
        )
        .expect("keys with no pin");

    every_action_is_refused_before_the_server(&service, &server, &session);
}

#[test]
fn the_pinned_list_follows_the_list_and_a_list_cut_back_below_it_is_refused() {
    let Joined {
        world,
        service,
        session,
        ..
    } = joined_world();
    let key = vault_key(&session);
    let first = super::transfer_tests::state_of(&service);
    let mut grown = first.clone();
    {
        let world = world.lock().expect("world");
        let list = grown.list().expect("list");
        let newcomer = DeviceIdentity::generate().expect("newcomer");
        use base64::Engine;
        let encode = |bytes: &[u8]| base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(bytes);
        let entry = sesame_sync::engine::add_entry(
            &world.identity,
            &list,
            &sesame_sync::engine::NewDevice {
                device_id: &newcomer.device_id,
                signing_key: &encode(&newcomer.signing_public_key()),
                package_key: &encode(&newcomer.package_public_key()),
            },
            &sesame_sync::engine::seal_label(
                &key,
                &world.vault_id,
                &newcomer.device_id,
                "Fictional tablet",
            )
            .expect("label"),
            0,
        )
        .expect("entry");
        grown.entries.push(entry);
    }

    let opened = crate::sync::sealing::checked_identity(inner(&service), &key, &grown)
        .expect("grown list accepted")
        .expect("keys");
    assert_eq!(opened.pinned_list().map(|pinned| pinned.index), Some(1));
    let reopened = crate::sync::sealing::checked_identity(inner(&service), &key, &grown)
        .expect("grown list accepted again")
        .expect("keys");
    assert_eq!(reopened.pinned_list().map(|pinned| pinned.index), Some(2));

    assert_eq!(
        crate::sync::sealing::checked_identity(inner(&service), &key, &first).err(),
        Some(SyncFailure::KeysUnusable)
    );
}

#[test]
fn leaving_with_unusable_keys_checks_the_password_and_forgets_this_phone_only() {
    let Joined {
        world,
        service,
        server,
        session,
        ..
    } = joined_world();
    let dir = inner(&service).dir.clone();
    world
        .lock()
        .expect("world")
        .identity
        .save_sealed(&files::identity_path(&dir), &adapter(&service), &OTHER_KEY)
        .expect("sealed under another key");
    let before = server.requests().len();

    assert_eq!(
        service
            .leave(Arc::clone(&session), b"fictional-wrong-password".to_vec())
            .err(),
        Some(SyncFailure::InvalidInput)
    );
    assert!(files::identity_path(&dir).exists());
    assert!(files::state_path(&dir).exists());

    assert!(service
        .leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("left"));
    assert_eq!(sync_requests_after(&server, before), 0);
    assert!(!files::identity_path(&dir).exists());
    assert!(!files::state_path(&dir).exists());
    assert!(files::read_connection(inner(&service))
        .expect("read")
        .is_some());
}

fn block_state_removal(service: &Arc<SyncService>) -> std::path::PathBuf {
    let meta = files::meta_path(&inner(service).dir);
    let _ = std::fs::remove_file(&meta);
    std::fs::create_dir_all(meta.join("held")).expect("meta path blocked");
    meta
}

#[test]
fn a_leave_cut_before_the_state_is_forgotten_keeps_the_keys_to_try_again() {
    let Joined {
        service, session, ..
    } = joined_world();
    let meta = block_state_removal(&service);

    let left = service
        .leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("the service took the removal");

    assert!(!left);
    assert!(files::identity_path(&inner(&service).dir).exists());
    std::fs::remove_dir_all(&meta).expect("unblocked");
    assert!(service
        .leave(Arc::clone(&session), PASSWORD.as_bytes().to_vec())
        .expect("left on retry"));
    assert!(!files::identity_path(&inner(&service).dir).exists());
}

#[test]
fn an_unlink_cut_before_the_state_is_forgotten_keeps_the_keys() {
    let Joined { service, .. } = joined_world();
    let meta = block_state_removal(&service);

    assert!(service.unlink().is_err());

    assert!(files::identity_path(&inner(&service).dir).exists());
    std::fs::remove_dir_all(&meta).expect("unblocked");
}
