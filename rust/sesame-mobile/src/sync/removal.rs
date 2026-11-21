use std::time::Duration;

use sesame_sync::coordinator::ManualRun;

use crate::session::VaultSession;
use crate::sync::{files, Inner, SyncFailure};

const QUIET_POLL: Duration = Duration::from_millis(250);
const QUIET_POLLS: u32 = 480;

pub(crate) struct Removal<'a> {
    inner: &'a Inner,
    _run: Option<ManualRun>,
}

fn wait_for_quiet(inner: &Inner) -> Option<ManualRun> {
    for _ in 0..QUIET_POLLS {
        if let Some(run) = inner.coordinator.begin_manual() {
            return Some(run);
        }
        inner.pause.pause(QUIET_POLL);
    }
    inner.coordinator.begin_manual()
}

pub(crate) fn begin<'a>(
    inner: &'a Inner,
    session: &VaultSession,
    master_password: &[u8],
) -> Removal<'a> {
    let run = wait_for_quiet(inner);
    let _ = crate::sync::leave::leave(inner, session, master_password);
    Removal { inner, _run: run }
}

impl Removal<'_> {
    pub(crate) fn finish(self) -> Result<(), SyncFailure> {
        let _ = crate::sync::link::unlink(self.inner);
        let wiped = files::remove_everything(&self.inner.dir);
        let key_deleted = self.inner.protector.delete_key().is_ok();
        wiped?;
        if key_deleted {
            Ok(())
        } else {
            Err(SyncFailure::StorageFailed)
        }
    }
}
