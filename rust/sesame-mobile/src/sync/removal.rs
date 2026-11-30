use std::time::Duration;

use sesame_sync::coordinator::ManualRun;

use crate::session::VaultSession;
use crate::sync::leave::Departure;
use crate::sync::protector::protected_files_exist;
use crate::sync::{files, Inner, SyncLeaveResult};

const QUIET_POLL: Duration = Duration::from_millis(250);
const QUIET_POLLS: u32 = 480;

pub(crate) struct Removal<'a> {
    inner: &'a Inner,
    session: &'a VaultSession,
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
    session: &'a VaultSession,
    master_password: &[u8],
) -> Removal<'a> {
    let run = wait_for_quiet(inner);
    inner.retirement.limit_server_time();
    let departure = crate::sync::leave::depart(inner, session, master_password);
    let revoked = crate::sync::link::revoke_connection(inner);
    inner.retirement.end_server_time();
    let leave = match departure {
        Ok((Departure::NotJoined, _)) if revoked => SyncLeaveResult::NotInSync,
        Ok((Departure::ServerKnows, _)) => SyncLeaveResult::Left,
        Ok((Departure::NotJoined | Departure::LocalOnly, _)) | Err(_) => {
            SyncLeaveResult::NotReached
        }
    };
    Removal {
        inner,
        session,
        _run: run,
        leave,
    }
}

impl Removal<'_> {
    pub(crate) fn leave(&self) -> SyncLeaveResult {
        self.leave
    }

    pub(crate) fn wipe_files(&self) -> bool {
        self.inner.retirement.retire();
        self.session
            .with_core(|_| Ok(files::remove_everything(&self.inner.dir).is_ok()))
            .unwrap_or(false)
    }

    pub(crate) fn delete_key(&self) -> bool {
        matches!(self.inner.protector.delete_key(), Ok(true))
    }

    pub(crate) fn wipe(&self) -> bool {
        let used_sync = protected_files_exist(&self.inner.dir) || files::key_left(&self.inner.dir);
        if !self.wipe_files() {
            return false;
        }
        if self.delete_key() || !used_sync {
            return true;
        }
        let _ = files::mark_key_left(&self.inner.dir);
        false
    }
}
