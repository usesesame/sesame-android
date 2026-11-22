use std::time::Duration;

use sesame_sync::coordinator::ManualRun;

use crate::session::VaultSession;
use crate::sync::leave::Departure;
use crate::sync::{files, Inner, SyncFailure, SyncLeaveResult};

const QUIET_POLL: Duration = Duration::from_millis(250);
const QUIET_POLLS: u32 = 480;

pub(crate) struct Removal<'a> {
    inner: &'a Inner,
    _run: Option<ManualRun>,
    leave: SyncLeaveResult,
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
    let leave = match crate::sync::leave::depart(inner, session, master_password) {
        Ok((Departure::NotJoined, _)) => SyncLeaveResult::NotInSync,
        Ok((Departure::ServerKnows, _)) => SyncLeaveResult::Left,
        Ok((Departure::LocalOnly, _)) | Err(_) => SyncLeaveResult::NotReached,
    };
    Removal {
        inner,
        _run: run,
        leave,
    }
}

impl Removal<'_> {
    pub(crate) fn finish(self) -> Result<SyncLeaveResult, SyncFailure> {
        self.inner.retirement.retire();
        let _ = crate::sync::link::unlink(self.inner);
        let wiped = files::remove_everything(&self.inner.dir);
        let key_deleted = self.inner.protector.delete_key().is_ok();
        wiped?;
        if key_deleted {
            Ok(self.leave)
        } else {
            Err(SyncFailure::StorageFailed)
        }
    }
}
