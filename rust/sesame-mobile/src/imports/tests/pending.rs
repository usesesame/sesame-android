use super::*;
use crate::error::MobileError;

fn previewed(core: &mut crate::session::SessionCore) -> String {
    core.preview_import("chrome-csv", CHROME_CSV.as_bytes())
        .expect("preview")
        .token
}

#[test]
fn a_preview_leaves_exactly_one_pending_import() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    assert!(core.pending_import.is_none());
    previewed(&mut core);
    assert!(core.pending_import.is_some());
}

#[test]
fn lock_clears_the_pending_import_and_the_token_is_refused_after_unlocking() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = previewed(&mut core);
    core.lock();
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, true).err(),
        Some(MobileError::Locked)
    );

    let mut reopened = reopened(&directory);
    assert_eq!(
        reopened.commit_import(&token, true).err(),
        Some(MobileError::ImportStale)
    );
    assert_eq!(item_count(&reopened), 0);
}

#[test]
fn any_other_commit_clears_the_pending_import() {
    let directory = TestDir::new();
    let mut core = core_with(&directory, |payload| {
        let mut entry = sesame_core::types::VaultEntry::default();
        entry.id = "existing".to_string();
        entry.title = "Existing".to_string();
        entry.revision = 1;
        payload.entries.push(entry);
    });
    let token = previewed(&mut core);
    core.set_favourite("existing", true)
        .expect("another commit");
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::ImportStale)
    );
    assert_eq!(item_count(&core), 1);
}

#[test]
fn a_new_preview_replaces_the_pending_import_and_the_old_token_is_refused() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let first = previewed(&mut core);
    let second = previewed(&mut core);
    assert_eq!(
        core.commit_import(&first, false).err(),
        Some(MobileError::ImportStale)
    );
    assert_eq!(item_count(&core), 0);

    let second = {
        let _ = second;
        previewed(&mut core)
    };
    core.commit_import(&second, false)
        .expect("the newest token works");
    assert_eq!(item_count(&core), 2);
}

#[test]
fn a_new_preview_that_fails_still_clears_the_older_pending_import() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = previewed(&mut core);
    assert!(core.preview_import("chrome-csv", b"not an export").is_err());
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::ImportStale)
    );
}

#[test]
fn cancelling_clears_the_pending_import() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = previewed(&mut core);
    core.cancel_import();
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::ImportStale)
    );
}

#[test]
fn an_unknown_or_blank_token_is_refused_and_drops_the_pending_import() {
    for wrong in ["", "   ", "not-the-token", "AAAAAAAAAAAAAAAA"] {
        let directory = TestDir::new();
        let mut core = empty_core(&directory);
        let token = previewed(&mut core);
        assert_eq!(
            core.commit_import(wrong, false).err(),
            Some(MobileError::ImportStale)
        );
        assert!(core.pending_import.is_none());
        assert_eq!(
            core.commit_import(&token, false).err(),
            Some(MobileError::ImportStale)
        );
        assert_eq!(item_count(&core), 0);
    }
}

#[test]
fn committing_without_any_preview_is_refused() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    assert_eq!(
        core.commit_import("anything", false).err(),
        Some(MobileError::ImportStale)
    );
}

#[test]
fn a_token_works_once() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = previewed(&mut core);
    core.commit_import(&token, false).expect("first commit");
    assert!(core.pending_import.is_none());
    assert_eq!(
        core.commit_import(&token, false).err(),
        Some(MobileError::ImportStale)
    );
    assert_eq!(item_count(&core), 2);
}

#[test]
fn a_token_with_surrounding_spaces_still_matches_as_on_the_desktop() {
    let directory = TestDir::new();
    let mut core = empty_core(&directory);
    let token = previewed(&mut core);
    core.commit_import(&format!(" {token} "), false)
        .expect("committed");
    assert_eq!(item_count(&core), 2);
}
