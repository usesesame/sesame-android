use super::*;
use crate::fixtures::FIXTURE_PASSWORD;
use crate::setup::create_vault;
use crate::test_support::{digest, target, TestDir};

fn pending_core(directory: &TestDir) -> (SessionCore, Vec<u8>) {
    let path = directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned();
    let created = create_vault(
        path.clone(),
        "Fictional phone vault".to_string(),
        FIXTURE_PASSWORD.as_bytes().to_vec(),
    )
    .expect("created");
    let kit = created.recovery_kit.clone();
    drop(created);
    let core = SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("reopened");
    (core, kit)
}

fn pending_release(core: &SessionCore) -> PendingRelease {
    PendingRelease {
        epoch: core.epoch,
        item_id: "fictional-item".to_string(),
        revision: 1,
        target: CanonicalTarget::new(&target("test.example.app", &[digest('a')])).expect("target"),
        deadline: Instant::now() + TICKET_LIFETIME,
    }
}

fn arm(core: &mut SessionCore) {
    let release = pending_release(core);
    core.pending.insert("fictional-ticket".to_string(), release);
    core.presence
        .grant(Instant::now(), core.epoch)
        .expect("granted");
    assert!(core.presence.require(Instant::now(), core.epoch).is_ok());
}

fn assert_ended(core: &SessionCore, before: u64) {
    assert_ne!(core.epoch(), before);
    assert!(core.pending.is_empty());
    assert!(core.presence.require(Instant::now(), core.epoch).is_err());
}

fn assert_untouched(core: &SessionCore, before: u64) {
    assert_eq!(core.epoch(), before);
    assert_eq!(core.pending.len(), 1);
    assert!(core.presence.require(Instant::now(), core.epoch).is_ok());
}

#[test]
fn resuming_setup_ends_pending_tickets_and_the_presence_grant() {
    let directory = TestDir::new();
    let (mut core, _) = pending_core(&directory);
    arm(&mut core);
    let before = core.epoch();
    core.resume_recovery_setup().expect("resumed");
    assert_ended(&core, before);
}

#[test]
fn completing_setup_ends_pending_tickets_and_the_presence_grant() {
    let directory = TestDir::new();
    let (mut core, _) = pending_core(&directory);
    let kit = core.resume_recovery_setup().expect("resumed");
    arm(&mut core);
    let before = core.epoch();
    core.complete_recovery_setup(&kit).expect("completed");
    assert_ended(&core, before);
    assert_eq!(core.setup_complete().ok(), Some(true));
}

#[test]
fn refused_setup_calls_leave_the_epoch_tickets_and_presence_alone() {
    let directory = TestDir::new();
    let (mut core, original) = pending_core(&directory);
    arm(&mut core);
    let before = core.epoch();
    assert!(matches!(
        core.complete_recovery_setup(b"AAAAA-BBBBB-CCCCC-DDDDD-EEEEE"),
        Err(MobileError::WrongRecoveryKit)
    ));
    assert!(matches!(
        core.complete_recovery_setup(b""),
        Err(MobileError::InvalidInput)
    ));
    assert_untouched(&core, before);
    core.complete_recovery_setup(&original).expect("completed");
    arm(&mut core);
    let complete = core.epoch();
    assert!(matches!(
        core.resume_recovery_setup(),
        Err(MobileError::SetupAlreadyComplete)
    ));
    assert!(matches!(
        core.complete_recovery_setup(&original),
        Err(MobileError::SetupAlreadyComplete)
    ));
    assert_untouched(&core, complete);
}

#[test]
fn a_failed_setup_write_leaves_the_epoch_tickets_and_presence_alone() {
    let directory = TestDir::new();
    let (mut core, original) = pending_core(&directory);
    std::fs::create_dir(directory.path("vault.sesame.prev")).expect("blocking folder");
    arm(&mut core);
    let before = core.epoch();
    assert!(matches!(
        core.complete_recovery_setup(&original),
        Err(MobileError::StorageFailed)
    ));
    assert!(matches!(
        core.resume_recovery_setup(),
        Err(MobileError::StorageFailed)
    ));
    assert_untouched(&core, before);
}
