use std::time::Instant;

use crate::error::MobileError;
use crate::fixtures::FIXTURE_PASSWORD;
use crate::search::ItemKind;
use crate::session::SessionCore;
use crate::test_support::TestDir;
use crate::write_support::*;

type Write = (&'static str, fn(&mut SessionCore));

fn presence(core: &SessionCore) -> Result<(), MobileError> {
    core.require_presence(Instant::now())
}

#[test]
fn a_commit_ends_a_live_presence_grant() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.grant_presence(Instant::now(), FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    assert!(presence(&core).is_ok());

    save(&mut core, ItemDraft::new(ItemKind::Identity, "Anything")).expect("saved");

    assert_eq!(presence(&core).err(), Some(MobileError::PresenceRequired));
}

#[test]
fn every_kind_of_write_ends_a_live_presence_grant() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    let writes: Vec<Write> = vec![
        ("favourite", |core| {
            core.set_favourite(IDENTITY_ID, false).expect("written")
        }),
        ("tag", |core| {
            core.add_tag(IDENTITY_ID, "fresh").expect("written")
        }),
        ("folder", |core| {
            core.create_folder("Brand new").expect("written");
        }),
        ("delete", |core| {
            core.delete_item(CARD_ID, 3).expect("written")
        }),
        ("restore", |core| {
            core.restore_item(CARD_ID).expect("written");
        }),
    ];
    for (name, write) in writes {
        core.grant_presence(Instant::now(), FIXTURE_PASSWORD.as_bytes())
            .expect("granted");
        assert!(presence(&core).is_ok(), "{name}");
        write(&mut core);
        assert_eq!(
            presence(&core).err(),
            Some(MobileError::PresenceRequired),
            "{name}"
        );
    }
}

#[test]
fn a_failed_commit_leaves_a_live_presence_grant_alone() {
    let directory = TestDir::new();
    let mut core = writable_core(&directory);
    core.grant_presence(Instant::now(), FIXTURE_PASSWORD.as_bytes())
        .expect("granted");
    std::fs::remove_file(directory.path("vault.sesame.prev")).ok();
    std::fs::create_dir(directory.path("vault.sesame.prev")).expect("blocking directory");
    assert_eq!(
        save(&mut core, ItemDraft::new(ItemKind::Identity, "Anything")).err(),
        Some(MobileError::StorageFailed)
    );
    assert!(presence(&core).is_ok());
}
