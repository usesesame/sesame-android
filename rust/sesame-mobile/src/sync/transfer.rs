use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::crypto::{encrypt_bytes, serialize_payload};
use sesame_core::loader::{LoadFailure, VaultLoader};
use sesame_core::types::{CipherBlob, VaultPayload};
use sesame_core::unix_timestamp;
use sesame_sync::canonical::{ProofError, ProofKind, MAX_CIPHERTEXT_BYTES};
use sesame_sync::checkpoint::Checkpoint;
use sesame_sync::engine::{
    build_header, check_peer_checkpoints, oldest_revision_to_compare, plan_header, verify_accepted,
    verify_server_view, PeerView, ServedCheckpoint, ServerView, VerifiedUpdate,
};
use sesame_sync::header::{verify_header_chain, Header};
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::state::{
    change_digest, checkpoint_due, decide_upload, landed_state, payload_digest, pending_outcome,
    UploadDecision,
};
use sesame_sync::wire::{
    headers_path, Accepted, Checkpoints, Entries, Headers, StateView, UploadBody,
    MAX_RESPONSE_BYTES, PATH_CHECKPOINTS, PATH_DEVICE_LIST, PATH_SNAPSHOT, PATH_SNAPSHOTS,
    PATH_STATE,
};

use crate::error::MobileError;
use crate::session::VaultSession;
use crate::sync::files::{read_meta, state_path, write_meta};
use crate::sync::http::{Call, CallProblem};
use crate::sync::key_check::KeyCheck;
use crate::sync::link::connect;
use crate::sync::protector::{require_key, KeyUse, ProtectionAdapter};
use crate::sync::{
    Inner, SyncFailure, SyncOutcome, SyncRunStatus, SYNC_HISTORY_NOT_KEPT_MESSAGE,
    SYNC_KEYS_UNUSABLE_MESSAGE, SYNC_LINK_ENDED_MESSAGE, SYNC_OTHER_KEY_MESSAGE,
    SYNC_OTHER_VAULT_MESSAGE, SYNC_TOO_LARGE_MESSAGE, SYNC_WAITING_FOR_NEW_KEY_MESSAGE,
};

const SEAL_OVERHEAD_BYTES: usize = 16;
pub(crate) const WAITING_FOR_NEW_KEY_RECHECK_SECS: u64 = 300;

#[cfg(test)]
thread_local! {
    pub(crate) static AFTER_LOCAL_DECISION: std::cell::RefCell<Option<Box<dyn FnOnce()>>> =
        const { std::cell::RefCell::new(None) };
}

#[cfg(test)]
fn run_after_local_decision() {
    let hook = AFTER_LOCAL_DECISION.with(|slot| slot.borrow_mut().take());
    if let Some(hook) = hook {
        hook();
    }
}

pub(crate) enum RunError {
    Offline,
    TryLater(u64),
    TooLarge,
    LinkEnded,
    Refused(String),
    Incompatible(String),
    Removed(String),
    Fork(String),
    HistoryNotKept,
    NotActivated(String),
    WaitingForNewKey,
    IdentityLost,
    Locked,
    Storage(String),
    SyncedDataUnopenable,
    VaultChanged,
    OtherVault,
    OtherKey,
    Invalid(String),
}

impl RunError {
    fn leaves_evidence(&self) -> bool {
        matches!(self, Self::Fork(_) | Self::HistoryNotKept)
    }

    fn message(&self) -> String {
        match self {
            Self::Offline => "Sesame could not reach Sesame Sync.".to_string(),
            Self::TryLater(_) => {
                "Sesame Sync is busy right now. Nothing changed on this phone.".to_string()
            }
            Self::TooLarge => SYNC_TOO_LARGE_MESSAGE.to_string(),
            Self::LinkEnded => SYNC_LINK_ENDED_MESSAGE.to_string(),
            Self::OtherVault => SYNC_OTHER_VAULT_MESSAGE.to_string(),
            Self::OtherKey => SYNC_OTHER_KEY_MESSAGE.to_string(),
            Self::HistoryNotKept => SYNC_HISTORY_NOT_KEPT_MESSAGE.to_string(),
            Self::WaitingForNewKey => SYNC_WAITING_FOR_NEW_KEY_MESSAGE.to_string(),
            Self::Refused(message)
            | Self::Incompatible(message)
            | Self::Removed(message)
            | Self::Fork(message)
            | Self::NotActivated(message)
            | Self::Storage(message)
            | Self::Invalid(message) => message.clone(),
            Self::IdentityLost => {
                "This phone's Sync identity can no longer be read. Leave Sync and join again."
                    .to_string()
            }
            Self::Locked => "Unlock the vault before syncing.".to_string(),
            Self::SyncedDataUnopenable => SyncFailure::SyncedDataUnopenable.to_string(),
            Self::VaultChanged => {
                "The vault changed while Sync was working. Try again.".to_string()
            }
        }
    }
}

pub(crate) fn run_failure(error: RunError) -> SyncFailure {
    match error {
        RunError::Offline => SyncFailure::Offline,
        RunError::TryLater(_) => SyncFailure::TryLater,
        RunError::TooLarge => SyncFailure::TooLarge,
        RunError::LinkEnded => SyncFailure::LinkEnded,
        RunError::Refused(_) => SyncFailure::ServerRefused,
        RunError::Incompatible(_) => SyncFailure::Incompatible,
        RunError::Removed(_) => SyncFailure::IdentityLost,
        RunError::Fork(_) => SyncFailure::Fork,
        RunError::HistoryNotKept => SyncFailure::HistoryNotKept,
        RunError::NotActivated(_) | RunError::WaitingForNewKey => SyncFailure::ServerRefused,
        RunError::IdentityLost => SyncFailure::IdentityLost,
        RunError::Locked => SyncFailure::Locked,
        RunError::Storage(_) => SyncFailure::StorageFailed,
        RunError::SyncedDataUnopenable => SyncFailure::SyncedDataUnopenable,
        RunError::VaultChanged => SyncFailure::VaultChanged,
        RunError::OtherVault => SyncFailure::OtherVault,
        RunError::OtherKey => SyncFailure::OtherKey,
        RunError::Invalid(_) => SyncFailure::Internal,
    }
}

impl From<CallProblem> for RunError {
    fn from(problem: CallProblem) -> Self {
        match problem {
            CallProblem::Offline => Self::Offline,
            CallProblem::TryLater(seconds) => Self::TryLater(seconds),
            CallProblem::VaultTooLarge | CallProblem::StorageFull => Self::TooLarge,
            CallProblem::LinkEnded => Self::LinkEnded,
            CallProblem::Incompatible(message) => Self::Incompatible(message),
            CallProblem::Removed => Self::Removed(
                "This device is no longer approved to sync. The local vault was kept.".to_string(),
            ),
            CallProblem::NotActivated => {
                Self::NotActivated("This device has not taken the new vault key yet.".to_string())
            }
            CallProblem::NotFound => Self::Removed(
                "The service no longer has this vault. The local vault was kept.".to_string(),
            ),
            CallProblem::TooLarge
            | CallProblem::Refused(_)
            | CallProblem::Conflict
            | CallProblem::Rejected => Self::Refused(problem.message()),
        }
    }
}

impl From<SyncFailure> for RunError {
    fn from(failure: SyncFailure) -> Self {
        match failure {
            SyncFailure::Offline => Self::Offline,
            SyncFailure::TryLater => Self::TryLater(sesame_sync::wire::BUSY_DEFAULT_SECS),
            SyncFailure::TooLarge => Self::TooLarge,
            SyncFailure::LinkEnded => Self::LinkEnded,
            SyncFailure::Incompatible => {
                Self::Incompatible("This version of Sesame can no longer use Sync.".to_string())
            }
            SyncFailure::IdentityLost => Self::IdentityLost,
            SyncFailure::VaultChanged => Self::VaultChanged,
            SyncFailure::SyncedDataUnopenable => Self::SyncedDataUnopenable,
            SyncFailure::OtherVault => Self::OtherVault,
            SyncFailure::OtherKey => Self::OtherKey,
            SyncFailure::StorageFailed => {
                Self::Storage("Sesame could not save Sync data.".to_string())
            }
            other => Self::Invalid(other.to_string()),
        }
    }
}

fn proof_error(error: ProofError) -> RunError {
    match error.kind {
        ProofKind::DeviceList | ProofKind::History => RunError::Fork(error.to_string()),
        ProofKind::HistoryNotKept => RunError::HistoryNotKept,
        ProofKind::Invalid => RunError::Refused(error.to_string()),
    }
}

pub(crate) fn mobile_error(error: MobileError) -> RunError {
    match error {
        MobileError::SyncStale => RunError::VaultChanged,
        MobileError::Locked => RunError::Locked,
        MobileError::VaultNewerFormat => RunError::Incompatible(
            "This vault was synced by a newer version of Sesame. Update Sesame on this phone. Nothing changed here."
                .to_string(),
        ),
        MobileError::PasswordIncorrect => {
            RunError::Invalid("That master password is not correct.".to_string())
        }
        _ => RunError::Storage("Sesame could not save the synced vault.".to_string()),
    }
}

pub(crate) fn session_failure(error: MobileError) -> SyncFailure {
    match error {
        MobileError::SyncStale => SyncFailure::VaultChanged,
        MobileError::Locked => SyncFailure::Locked,
        MobileError::VaultNewerFormat => SyncFailure::Incompatible,
        MobileError::PasswordIncorrect => SyncFailure::InvalidInput,
        _ => SyncFailure::StorageFailed,
    }
}

pub(crate) struct Refreshed {
    pub(crate) server: StateView,
    pub(crate) update: VerifiedUpdate,
    pub(crate) peer_confirmed_at: Option<u64>,
    pub(crate) signers_after_head: Vec<String>,
}

fn parse<T: serde::de::DeserializeOwned>(bytes: &[u8]) -> Result<T, RunError> {
    serde_json::from_slice(bytes)
        .map_err(|_| RunError::Refused("Sesame could not read the Sync response.".to_string()))
}

fn peer_history_outcome(
    fetched: Option<Vec<Header>>,
    head: Option<&Header>,
) -> (Vec<Header>, bool) {
    let Some(plain) = fetched else {
        return (Vec::new(), true);
    };
    let reaches_head = match (plain.last(), head) {
        (Some(last), Some(head)) => last.digest() == head.digest(),
        _ => false,
    };
    if reaches_head {
        (plain, false)
    } else {
        (Vec::new(), true)
    }
}

pub(crate) fn headers_through_head(
    served: impl IntoIterator<Item = Header>,
    head: Option<&Header>,
) -> Vec<Header> {
    let head_revision = head.map_or(0, |head| head.revision);
    served
        .into_iter()
        .filter(|header| header.revision <= head_revision)
        .collect()
}

fn history_for_peers(
    client: &Call,
    update: &VerifiedUpdate,
    own_device_id: &str,
    checkpoints: &[ServedCheckpoint],
) -> Result<(Vec<Header>, bool), RunError> {
    let Some(oldest) = oldest_revision_to_compare(update.head.as_ref(), own_device_id, checkpoints)
    else {
        return Ok((Vec::new(), false));
    };
    let Ok(bytes) = client.get(
        &headers_path(oldest.saturating_sub(1)),
        MAX_RESPONSE_BYTES as i64,
    ) else {
        return Ok(peer_history_outcome(None, update.head.as_ref()));
    };
    let served: Headers = parse(&bytes)?;
    let plain = headers_through_head(
        served.headers.into_iter().map(|item| item.header),
        update.head.as_ref(),
    );
    verify_header_chain(&update.list, None, &plain).map_err(proof_error)?;
    Ok(peer_history_outcome(Some(plain), update.head.as_ref()))
}

pub(crate) fn refresh(
    client: &Call,
    state: &sesame_sync::state::SyncState,
) -> Result<Refreshed, RunError> {
    let refreshed = refresh_history(client, state)?;
    require_newest_under_held_key(state, &refreshed.update)?;
    Ok(refreshed)
}

pub(crate) fn refresh_history(
    client: &Call,
    state: &sesame_sync::state::SyncState,
) -> Result<Refreshed, RunError> {
    let peer_checkpoints: Option<Vec<ServedCheckpoint>> = client
        .get(PATH_CHECKPOINTS, MAX_RESPONSE_BYTES as i64)
        .ok()
        .and_then(|bytes| parse::<Checkpoints>(&bytes).ok())
        .map(|view| view.checkpoints);
    let _peer_checkpoints_missing = peer_checkpoints.is_none();
    let server: StateView = parse(&client.get(PATH_STATE, MAX_RESPONSE_BYTES as i64)?)?;
    if server.vault_id != state.vault_id {
        return Err(RunError::Invalid(
            "This device is set up for a different synced vault.".to_string(),
        ));
    }
    let known = u64::try_from(state.entries.len())
        .map_err(|_| RunError::Invalid("The stored device list is too long.".to_string()))?;
    let entries_after: Entries = parse(&client.get(
        &format!("{PATH_DEVICE_LIST}?after={known}"),
        MAX_RESPONSE_BYTES as i64,
    )?)?;
    let after = match &state.head {
        Some(head) => head.revision.saturating_sub(1),
        None => server.current_revision.saturating_sub(1),
    };
    let headers = if server.current_revision == 0 {
        Vec::new()
    } else {
        let mut collected = Vec::new();
        let mut cursor = after;
        loop {
            let page: Headers =
                parse(&client.get(&headers_path(cursor), MAX_RESPONSE_BYTES as i64)?)?;
            let count = page.headers.len();
            if let Some(last) = page.headers.last() {
                cursor = last.header.revision;
            }
            collected.extend(page.headers);
            if collected.len() > sesame_sync::wire::MAX_HEADERS {
                return Err(RunError::Fork(
                    "The service returned more history than Sesame will read.".to_string(),
                ));
            }
            if count < sesame_sync::wire::HEADER_PAGE_SIZE {
                break;
            }
        }
        collected
    };
    let update = verify_server_view(
        state,
        &client.instance_key,
        &ServerView {
            entries_after: &entries_after.entries,
            headers: &headers,
            latest_revision: server.current_revision,
        },
    )
    .map_err(proof_error)?;
    let mut in_view = headers
        .iter()
        .map(|served| &served.header)
        .filter(|header| header.revision <= server.current_revision);
    let signers_after_head: Vec<String> = match &state.head {
        Some(head) => in_view
            .filter(|header| header.revision > head.revision)
            .map(|header| header.device_id.clone())
            .collect(),
        None => in_view
            .next_back()
            .map(|header| header.device_id.clone())
            .into_iter()
            .collect(),
    };
    let peer_confirmed_at = match peer_checkpoints {
        Some(checkpoints) if !checkpoints.is_empty() => {
            let (history, _history_missing) =
                history_for_peers(client, &update, &state.device_id, &checkpoints)?;
            check_peer_checkpoints(
                &update.list,
                update.head.as_ref(),
                &state.device_id,
                &PeerView {
                    checkpoints: &checkpoints,
                    history: &history,
                },
                unix_timestamp(),
            )
            .map_err(proof_error)?
            .confirmed_at
        }
        _ => None,
    };
    Ok(Refreshed {
        server,
        update,
        peer_confirmed_at,
        signers_after_head,
    })
}

fn newest_is_under_an_older_key(
    state: &sesame_sync::state::SyncState,
    update: &VerifiedUpdate,
) -> bool {
    update.head != state.head
        && update
            .head
            .as_ref()
            .is_some_and(|newest| newest.vault_epoch < state.activated_epoch)
}

fn only_devices_that_left_signed_after_the_head(
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> bool {
    let list = &refreshed.update.list;
    newest_is_under_an_older_key(state, &refreshed.update)
        && !refreshed.signers_after_head.is_empty()
        && refreshed.signers_after_head.iter().all(|signer| {
            *signer == state.device_id || list.member_at(signer, list.head()).is_none()
        })
}

pub(crate) fn require_newest_under_held_key(
    state: &sesame_sync::state::SyncState,
    update: &VerifiedUpdate,
) -> Result<(), RunError> {
    if newest_is_under_an_older_key(state, update) {
        return Err(RunError::WaitingForNewKey);
    }
    Ok(())
}

fn publishes_over_devices_that_left(
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> Result<bool, RunError> {
    if state.head.is_some() && only_devices_that_left_signed_after_the_head(state, refreshed) {
        return Ok(true);
    }
    require_newest_under_held_key(state, &refreshed.update)?;
    Ok(false)
}

fn head_is_under_an_older_key(
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> bool {
    refreshed.server.current_revision == state.head_revision()
        && state
            .head
            .as_ref()
            .is_some_and(|head| head.vault_epoch < state.activated_epoch)
}

pub(crate) fn new_kit_unconfirmed(inner: &Inner) -> bool {
    sesame_sync::rekey_journal::is_pending(&crate::sync::files::journal_path(&inner.dir))
}

fn take_the_winner(
    inner: &Inner,
    client: &Call,
    session: &VaultSession,
    state: &mut sesame_sync::state::SyncState,
    expected_epoch: u64,
) -> Result<TransferRun, RunError> {
    let refreshed = refresh(client, state)?;
    if refreshed.server.current_revision <= state.head_revision() {
        return Ok(TransferRun::UpToDate);
    }
    let remote = fetch_remote(client, &refreshed)?;
    let (_bytes, payload) = decrypt_remote(session, &remote)?;
    pull_remote(
        inner,
        session,
        state,
        &refreshed,
        Pull {
            remote: &remote,
            payload,
            replaces_changes: true,
        },
        expected_epoch,
    )?;
    Ok(TransferRun::Pulled)
}

fn settle_conflict(
    inner: &Inner,
    client: &Call,
    session: &VaultSession,
    state: &mut sesame_sync::state::SyncState,
    refreshed: &Refreshed,
    expected_epoch: u64,
) -> Result<TransferRun, RunError> {
    let remote = fetch_remote(client, refreshed)?;
    let (_bytes, payload) = decrypt_remote(session, &remote)?;
    if has_same_changes_as_local(session, &payload, expected_epoch)? {
        pull_remote(
            inner,
            session,
            state,
            refreshed,
            Pull {
                remote: &remote,
                payload,
                replaces_changes: false,
            },
            expected_epoch,
        )?;
        return Ok(TransferRun::Pulled);
    }
    conflict(inner, state, refreshed)?;
    Ok(TransferRun::Conflict)
}

pub(crate) fn require_active(
    inner: &Inner,
    vault_key: &[u8; 32],
    refreshed: &Refreshed,
    state: &sesame_sync::state::SyncState,
) -> Result<(), RunError> {
    let device_id = state.device_id.as_str();
    if refreshed.server.device_state != "approved" {
        return Err(RunError::Removed(
            "This device is no longer approved to sync. The local vault was kept.".to_string(),
        ));
    }
    match refreshed.update.list.member(device_id) {
        Some(member) if member.removed_index == 0 => {}
        _ => {
            return Err(RunError::Removed(
                "This device is no longer in the vault's device list. The local vault was kept."
                    .to_string(),
            ))
        }
    }
    if state.activated_epoch != refreshed.update.list.epoch() {
        return Err(not_activated());
    }
    require_no_key_change(inner, vault_key, state.activated_epoch)
}

fn not_activated() -> RunError {
    RunError::NotActivated("This device has not taken the new vault key yet.".to_string())
}

fn require_no_key_change(
    inner: &Inner,
    vault_key: &[u8; 32],
    activated_epoch: u64,
) -> Result<(), RunError> {
    crate::sync::sealing::forget_finished_join_journal(inner, vault_key);
    let pending =
        sesame_sync::rekey_journal::is_pending(&crate::sync::files::journal_path(&inner.dir));
    if pending && !crate::sync::key::adoption_applied(inner, vault_key, activated_epoch) {
        Err(not_activated())
    } else {
        Ok(())
    }
}

fn require_key_for(inner: &Inner, purpose: KeyUse) -> Result<(), RunError> {
    require_key(&inner.dir, &inner.protector, purpose).map_err(|failure| match failure {
        SyncFailure::IdentityLost => RunError::IdentityLost,
        _ => RunError::Storage("Sesame Sync device protection is unavailable.".to_string()),
    })
}

pub(crate) fn save_state(
    inner: &Inner,
    state: &sesame_sync::state::SyncState,
) -> Result<(), RunError> {
    require_key_for(inner, KeyUse::Write)?;
    let protector = ProtectionAdapter::new(std::sync::Arc::clone(&inner.protector));
    sesame_sync::state::write_protected_with(&state_path(&inner.dir), state, &protector)
        .map_err(|_| RunError::Storage("Sesame could not save Sync state.".to_string()))
}

pub(crate) fn load_join_state(
    inner: &Inner,
) -> Result<Option<sesame_sync::state::SyncState>, SyncFailure> {
    load_state(inner).map_err(|error| match error {
        RunError::IdentityLost => SyncFailure::IdentityLost,
        _ => SyncFailure::StorageFailed,
    })
}

pub(crate) fn load_state(inner: &Inner) -> Result<Option<sesame_sync::state::SyncState>, RunError> {
    require_key_for(inner, KeyUse::Read)?;
    let protector = ProtectionAdapter::new(std::sync::Arc::clone(&inner.protector));
    Ok(sesame_sync::state::read_protected_with(
        &state_path(&inner.dir),
        &protector,
    ))
}

pub(crate) struct Remote {
    pub(crate) header: Header,
    pub(crate) ciphertext: String,
    pub(crate) accepted_at: String,
}

pub(crate) fn fetch_remote(client: &Call, refreshed: &Refreshed) -> Result<Remote, RunError> {
    let head = refreshed
        .update
        .head
        .clone()
        .ok_or_else(|| RunError::Refused("This vault has not been synced yet.".to_string()))?;
    let body: sesame_sync::wire::ServedSnapshot =
        parse(&client.get(PATH_SNAPSHOT, MAX_RESPONSE_BYTES as i64)?)?;
    if body.header.digest() != head.digest() {
        return Err(RunError::Fork(
            "The snapshot the service sent is not the one its history names.".to_string(),
        ));
    }
    Ok(Remote {
        header: head,
        ciphertext: body.ciphertext,
        accepted_at: body.accepted_at,
    })
}

pub(crate) struct JoinedVault {
    vault_id: String,
    epoch: u64,
    key_check: Option<KeyCheck>,
}

impl JoinedVault {
    pub(crate) fn load(inner: &Inner, state: &sesame_sync::state::SyncState) -> Self {
        Self {
            vault_id: state.vault_id.clone(),
            epoch: state.activated_epoch,
            key_check: crate::sync::key_check::load(inner),
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum VaultFit {
    Joined,
    OtherVault,
    OtherKey,
}

impl VaultFit {
    fn refusal(self) -> Option<RunError> {
        match self {
            Self::Joined => None,
            Self::OtherVault => Some(RunError::OtherVault),
            Self::OtherKey => Some(RunError::OtherKey),
        }
    }
}

pub(crate) fn is_joined_vault(
    joined: &JoinedVault,
    vault: &sesame_core::UnlockedVault,
) -> Result<VaultFit, MobileError> {
    let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
    if payload.vault_id.as_deref() != Some(joined.vault_id.as_str()) {
        return Ok(VaultFit::OtherVault);
    }
    drop(payload);
    let sealed_with_current_key = joined
        .key_check
        .as_ref()
        .is_some_and(|check| check.describes_vault(&joined.vault_id, joined.epoch, vault));
    Ok(if sealed_with_current_key {
        VaultFit::Joined
    } else {
        VaultFit::OtherKey
    })
}

pub(crate) fn seals_with_current_key(inner: &Inner, vault: &sesame_core::UnlockedVault) -> bool {
    let Ok(Some(state)) = load_state(inner) else {
        return false;
    };
    if state.pending_join.is_some() {
        return false;
    }
    is_joined_vault(&JoinedVault::load(inner, &state), vault)
        .is_ok_and(|fit| fit == VaultFit::Joined)
}

pub(crate) fn require_joined_vault(
    session: &VaultSession,
    joined: &JoinedVault,
) -> Result<(), RunError> {
    let fit = session
        .with_core(|core| is_joined_vault(joined, core.vault_ref()?))
        .map_err(mobile_error)?;
    fit.refusal().map_or(Ok(()), Err)
}

pub(crate) fn digest_after_commit(payload: &VaultPayload) -> Result<String, String> {
    change_digest(payload)
}

pub(crate) struct LocalView {
    pub(crate) changed: bool,
    pub(crate) epoch: u64,
}

pub(crate) fn local_changes(
    inner: &Inner,
    session: &VaultSession,
    state: &mut sesame_sync::state::SyncState,
) -> Result<LocalView, RunError> {
    let joined = JoinedVault::load(inner, state);
    let mut settled = Ok(None);
    let view = session
        .with_core(|core| {
            let vault = core.vault_mut_for_sync()?;
            if let Some(refusal) = is_joined_vault(&joined, vault)?.refusal() {
                return Ok(Err(refusal));
            }
            crate::sync::upgrade::recall(inner, vault);
            let changed = crate::sync::upgrade::vault_has_local_changes(state, vault)
                .map_err(|_| MobileError::Internal)?;
            settled = crate::sync::upgrade::settle(inner, state, &joined, vault);
            Ok(Ok(LocalView {
                changed,
                epoch: core.sync_epoch(),
            }))
        })
        .map_err(mobile_error)??;
    if let Some(next) = settled? {
        *state = next;
    }
    Ok(view)
}

fn decrypt_remote(
    session: &VaultSession,
    remote: &Remote,
) -> Result<(Vec<u8>, VaultPayload), RunError> {
    session
        .with_core(|core| Ok(decrypt_remote_payload(core.vault_ref()?, remote)))
        .map_err(mobile_error)?
}

pub(crate) fn decrypt_remote_payload(
    vault: &sesame_core::UnlockedVault,
    remote: &Remote,
) -> Result<(Vec<u8>, VaultPayload), RunError> {
    let ciphertext = URL_SAFE_NO_PAD
        .decode(&remote.ciphertext)
        .map_err(|_| RunError::SyncedDataUnopenable)?;
    remote
        .header
        .verify_ciphertext(&ciphertext)
        .map_err(|_| RunError::SyncedDataUnopenable)?;
    let blob = CipherBlob {
        nonce: remote.header.nonce.clone(),
        ciphertext: remote.ciphertext.clone(),
    };
    let mut refusal = None;
    let authenticated = vault
        .expose_vault_key(|key| {
            VaultLoader::open_snapshot(remote.header.version, key, &blob, &remote.header.aad())
                .map_err(|failure| {
                    refusal = Some(if matches!(failure, LoadFailure::RecoveryRequired { .. }) {
                        mobile_error(MobileError::VaultNewerFormat)
                    } else {
                        RunError::SyncedDataUnopenable
                    });
                    "Sesame could not open the synced vault.".to_string()
                })
        })
        .map_err(|_| refusal.unwrap_or_else(|| mobile_error(MobileError::Internal)))?;
    Ok((
        authenticated.bytes().to_vec(),
        (*authenticated.payload()).clone(),
    ))
}

pub(crate) struct CopyBefore<'a> {
    pub(crate) inner: &'a Inner,
    pub(crate) applied_revision: u64,
}

fn keep_recovery_copy(
    copy: &CopyBefore<'_>,
    vault: &sesame_core::UnlockedVault,
    local: &VaultPayload,
) -> Result<(), MobileError> {
    crate::sync::files::require_writable(copy.inner).map_err(|_| MobileError::StorageFailed)?;
    let bytes =
        zeroize::Zeroizing::new(serde_json::to_vec(local).map_err(|_| MobileError::Internal)?);
    let directory = sesame_sync::conflict_backup::backup_dir(&copy.inner.dir);
    let written = sesame_sync::conflict_backup::write_verified(
        &directory,
        vault,
        sesame_sync::conflict_backup::Side::ThisDevice,
        i64::try_from(copy.applied_revision).unwrap_or(i64::MAX),
        &bytes,
        &unix_timestamp().to_string(),
    )
    .map_err(|_| MobileError::StorageFailed)?;
    let _ = sesame_sync::conflict_backup::prune_counting(&directory, &[written]);
    Ok(())
}

pub(crate) fn apply_remote(
    session: &VaultSession,
    joined: &JoinedVault,
    expected_epoch: u64,
    mut payload: VaultPayload,
    copy_before: Option<CopyBefore<'_>>,
) -> Result<String, RunError> {
    session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            if let Some(refusal) = is_joined_vault(joined, core.vault_ref()?)?.refusal() {
                return Ok(Err(refusal));
            }
            let local = core.open_payload()?;
            if let Some(copy) = copy_before.as_ref() {
                keep_recovery_copy(copy, core.vault_ref()?, &local)?;
            }
            payload.keep_newer_use_from(&local);
            drop(local);
            let digest = digest_after_commit(&payload).map_err(|_| MobileError::Internal)?;
            core.sync_commit_payload(expected_epoch, payload)?;
            Ok(Ok(digest))
        })
        .map_err(mobile_error)?
}

fn build_upload(
    session: &VaultSession,
    identity: &DeviceIdentity,
    joined: &JoinedVault,
    list: &sesame_sync::devicelist::DeviceList,
    base: &UploadBase<'_>,
) -> Result<(Header, Vec<u8>, String, u64), RunError> {
    let plan = plan_header(&identity.device_id, list, base.previous).map_err(proof_error)?;
    let expected_digest = base.expected_digest;
    let built = session
        .with_core(|core| {
            let vault = core.vault_mut_for_sync()?;
            if let Some(refusal) = is_joined_vault(joined, vault)?.refusal() {
                return Ok(Err(refusal));
            }
            let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
            let bytes = serde_json::to_vec(&*payload).map_err(|_| MobileError::Internal)?;
            if expected_digest.is_some_and(|expected| expected != payload_digest(&bytes)) {
                return Err(MobileError::SyncStale);
            }
            let digest = change_digest(&payload).map_err(|_| MobileError::Internal)?;
            let padded = serialize_payload(&payload).map_err(|_| MobileError::Internal)?;
            if padded.len() + SEAL_OVERHEAD_BYTES > MAX_CIPHERTEXT_BYTES as usize {
                return Ok(Err(RunError::TooLarge));
            }
            let blob = vault
                .expose_vault_key(|key| encrypt_bytes(key, &padded, &plan.aad()))
                .map_err(|_| MobileError::Internal)?;
            let nonce = URL_SAFE_NO_PAD
                .decode(&blob.nonce)
                .map_err(|_| MobileError::Internal)?;
            let ciphertext = URL_SAFE_NO_PAD
                .decode(&blob.ciphertext)
                .map_err(|_| MobileError::Internal)?;
            Ok(Ok((
                nonce,
                ciphertext,
                digest,
                payload.entries.len() as u64,
            )))
        })
        .map_err(mobile_error)?;
    let (nonce, ciphertext, digest, entries) = built?;
    let header = build_header(identity, &plan, &nonce, &ciphertext);
    Ok((header, ciphertext, digest, entries))
}

pub(crate) struct UploadBase<'a> {
    pub(crate) previous: Option<&'a Header>,
    pub(crate) expected_digest: Option<&'a str>,
}

pub(crate) fn upload(
    inner: &Inner,
    client: &Call,
    identity: &DeviceIdentity,
    session: &VaultSession,
    state: &mut sesame_sync::state::SyncState,
    refreshed: &Refreshed,
    base: UploadBase<'_>,
) -> Result<u64, RunError> {
    if state.activated_epoch != refreshed.update.list.epoch() {
        return Err(not_activated());
    }
    let joined = JoinedVault::load(inner, state);
    let (header, ciphertext, digest, _entries) =
        build_upload(session, identity, &joined, &refreshed.update.list, &base)?;
    let encoded = URL_SAFE_NO_PAD.encode(&ciphertext);
    let staged = {
        let mut staged = state.clone();
        staged.entries = refreshed.update.entries.clone();
        staged.pending_upload = Some(sesame_sync::state::PendingUpload {
            header: header.clone(),
            payload_digest: digest.clone(),
        });
        staged
    };
    save_state(inner, &staged)?;
    let body = serde_json::to_vec(&UploadBody {
        header: &header,
        ciphertext: &encoded,
    })
    .map_err(|_| RunError::Refused("Sesame could not prepare the upload.".to_string()))?;
    let raw = client
        .signed(
            identity,
            "POST",
            PATH_SNAPSHOTS,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(RunError::from)?;
    let accepted: Accepted = parse(&raw)?;
    let receipt = verify_accepted(
        &header,
        &accepted.digest,
        accepted.revision,
        &accepted.receipt,
        &accepted.accepted_at,
        &client.instance_key,
    )
    .map_err(proof_error)?;
    state.pending_upload = None;
    state.entries = refreshed.update.entries.clone();
    state.head = Some(header.clone());
    state.payload_digest = digest;
    state.receipt = Some(receipt);
    save_state(inner, state)?;
    Ok(header.revision)
}

fn conflict(
    inner: &Inner,
    state: &mut sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> Result<(), RunError> {
    state.entries = refreshed.update.entries.clone();
    save_state(inner, state)?;
    Ok(())
}

fn has_same_changes_as_local(
    session: &VaultSession,
    remote: &VaultPayload,
    expected_epoch: u64,
) -> Result<bool, RunError> {
    session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            let local = core.open_payload()?;
            let local_digest = change_digest(&local).map_err(|_| MobileError::Internal)?;
            let remote_digest = change_digest(remote).map_err(|_| MobileError::Internal)?;
            Ok(local_digest == remote_digest)
        })
        .map_err(mobile_error)
}

struct Pull<'a> {
    remote: &'a Remote,
    payload: VaultPayload,
    replaces_changes: bool,
}

fn pull_remote(
    inner: &Inner,
    session: &VaultSession,
    state: &mut sesame_sync::state::SyncState,
    refreshed: &Refreshed,
    pull: Pull<'_>,
    expected_epoch: u64,
) -> Result<(), RunError> {
    let remote = pull.remote;
    let digest = apply_remote(
        session,
        &JoinedVault::load(inner, state),
        expected_epoch,
        pull.payload,
        pull.replaces_changes.then(|| CopyBefore {
            inner,
            applied_revision: state.head_revision(),
        }),
    )?;
    state.entries = refreshed.update.entries.clone();
    state.head = Some(remote.header.clone());
    state.payload_digest = digest;
    state.receipt = refreshed.update.receipt.clone();
    save_state(inner, state)
}

pub(crate) fn post_checkpoint(
    inner: &Inner,
    client: &Call,
    identity: &DeviceIdentity,
    state: &mut sesame_sync::state::SyncState,
) -> bool {
    let Ok(list) = state.list() else {
        return false;
    };
    if state.activated_epoch != list.epoch() {
        return false;
    }
    let head = state.head.as_ref();
    let now = unix_timestamp();
    let revision = head.map_or(0, |header| header.revision);
    if !checkpoint_due(state.last_checkpoint.as_ref(), list.head(), revision, now) {
        return false;
    }
    let checkpoint =
        identity.sign_checkpoint(Checkpoint::observe(&list, head, &state.device_id, now));
    let body = match serde_json::to_vec(&sesame_sync::wire::CheckpointBody {
        checkpoint: &checkpoint,
    }) {
        Ok(body) => body,
        Err(_) => return false,
    };
    if client
        .signed(
            identity,
            "POST",
            PATH_CHECKPOINTS,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .is_err()
    {
        return false;
    }
    state.last_checkpoint = Some(sesame_sync::state::PostedCheckpoint {
        device_list_index: checkpoint.device_list_index,
        header_revision: checkpoint.header_revision,
        at: now,
    });
    let _ = save_state(inner, state);
    let _ = write_meta(inner, now);
    true
}

fn status_from(
    inner: &Inner,
    state: Option<&sesame_sync::state::SyncState>,
    outcome: SyncOutcome,
    alarm: Option<String>,
    peer_confirmed_at: Option<u64>,
) -> SyncRunStatus {
    status_waiting(inner, state, outcome, alarm, peer_confirmed_at, None)
}

fn status_waiting(
    inner: &Inner,
    state: Option<&sesame_sync::state::SyncState>,
    outcome: SyncOutcome,
    alarm: Option<String>,
    peer_confirmed_at: Option<u64>,
    retry_after_secs: Option<u64>,
) -> SyncRunStatus {
    let device_count = state
        .and_then(|state| state.list().ok())
        .map(|list| list.current().len() as u32)
        .unwrap_or(0);
    SyncRunStatus {
        outcome,
        enrolled: state.is_some(),
        revision: state.map_or(0, |state| state.head_revision()),
        vault_epoch: state.map_or(0, |state| state.activated_epoch),
        device_count,
        last_confirmed_at: read_meta(&inner.dir),
        peer_confirmed_at,
        alarm,
        retry_after_secs,
    }
}

fn status_for_error(
    inner: &Inner,
    state: Option<&sesame_sync::state::SyncState>,
    error: &RunError,
    peer_confirmed_at: Option<u64>,
) -> Result<SyncRunStatus, SyncFailure> {
    let (outcome, alarm) = match error {
        RunError::Offline => (SyncOutcome::Offline, None),
        RunError::TryLater(seconds) => {
            return Ok(status_waiting(
                inner,
                state,
                SyncOutcome::TryLater,
                None,
                peer_confirmed_at,
                Some(*seconds),
            ))
        }
        RunError::TooLarge => (SyncOutcome::TooLarge, Some(error.message())),
        RunError::LinkEnded => (SyncOutcome::LinkEnded, Some(error.message())),
        RunError::Refused(message) => (SyncOutcome::ServerRefused, Some(message.clone())),
        RunError::Incompatible(message) => {
            (SyncOutcome::IncompatibleVersion, Some(message.clone()))
        }
        RunError::Removed(message) => (SyncOutcome::LeftOrRemoved, Some(message.clone())),
        RunError::Fork(message) => (SyncOutcome::ForkAlarm, Some(message.clone())),
        RunError::HistoryNotKept => (SyncOutcome::HistoryNotKept, Some(error.message())),
        RunError::NotActivated(message) => (SyncOutcome::NeedsNewKey, Some(message.clone())),
        RunError::WaitingForNewKey => {
            return Ok(status_waiting(
                inner,
                state,
                SyncOutcome::WaitingForNewKey,
                Some(error.message()),
                peer_confirmed_at,
                Some(WAITING_FOR_NEW_KEY_RECHECK_SECS),
            ))
        }
        RunError::IdentityLost => (SyncOutcome::IdentityLost, Some(error.message())),
        RunError::OtherVault => (SyncOutcome::OtherVault, Some(error.message())),
        RunError::OtherKey => (SyncOutcome::OtherKey, Some(error.message())),
        RunError::Locked => return Err(SyncFailure::Locked),
        RunError::Storage(_) => return Err(SyncFailure::StorageFailed),
        RunError::SyncedDataUnopenable => return Err(SyncFailure::SyncedDataUnopenable),
        RunError::VaultChanged => return Err(SyncFailure::VaultChanged),
        RunError::Invalid(_) => return Err(SyncFailure::Internal),
    };
    Ok(status_from(inner, state, outcome, alarm, peer_confirmed_at))
}

enum TransferRun {
    UpToDate,
    Pulled,
    Pushed,
    Conflict,
}

fn run_transfer(
    inner: &Inner,
    client: &Call,
    session: &VaultSession,
    identity: &DeviceIdentity,
    vault_key: &[u8; 32],
    state: &mut sesame_sync::state::SyncState,
) -> Result<(TransferRun, Option<u64>), RunError> {
    require_no_key_change(inner, vault_key, state.activated_epoch)?;
    require_joined_vault(session, &JoinedVault::load(inner, state))?;
    let mut refreshed = refresh_history(client, state)?;
    require_active(inner, vault_key, &refreshed, state)?;
    if let Some(pending) = state.pending_upload.clone() {
        let head_digest = refreshed.update.head.as_ref().map(Header::digest);
        match pending_outcome(
            &pending,
            state.head_revision(),
            refreshed.server.current_revision,
            head_digest.as_deref(),
        ) {
            sesame_sync::state::PendingOutcome::Landed => {
                let receipt =
                    refreshed.update.receipt.clone().ok_or_else(|| {
                        RunError::Refused("The service sent no receipt.".to_string())
                    })?;
                *state = landed_state(state, &pending, refreshed.update.entries.clone(), receipt);
                save_state(inner, state)?;
            }
            sesame_sync::state::PendingOutcome::NotLanded
            | sesame_sync::state::PendingOutcome::Diverged => {
                state.pending_upload = None;
                save_state(inner, state)?;
            }
        }
        refreshed = refresh_history(client, state)?;
        require_active(inner, vault_key, &refreshed, state)?;
    }
    let publish_over = publishes_over_devices_that_left(state, &refreshed)?;
    if state.entries != refreshed.update.entries {
        state.entries = refreshed.update.entries.clone();
        save_state(inner, state)?;
    }
    let local = local_changes(inner, session, state)?;
    #[cfg(test)]
    run_after_local_decision();
    let wants_upload =
        publish_over || local.changed || head_is_under_an_older_key(state, &refreshed);
    let choice = if wants_upload && new_kit_unconfirmed(inner) {
        sesame_sync::flow::TransferChoice::AlreadyCurrent
    } else if wants_upload {
        sesame_sync::flow::TransferChoice::Upload
    } else if refreshed.server.current_revision > state.head_revision() {
        sesame_sync::flow::TransferChoice::Download {
            server_revision: refreshed.server.current_revision,
        }
    } else {
        sesame_sync::flow::TransferChoice::AlreadyCurrent
    };
    let run = match choice {
        sesame_sync::flow::TransferChoice::Upload if publish_over => {
            let previous = refreshed.update.head.clone();
            let conflict = crate::sync::http::CallProblem::Conflict.message();
            match upload(
                inner,
                client,
                identity,
                session,
                state,
                &refreshed,
                UploadBase {
                    previous: previous.as_ref(),
                    expected_digest: None,
                },
            ) {
                Err(RunError::Refused(message)) if message == conflict && !local.changed => {
                    take_the_winner(inner, client, session, state, local.epoch)?
                }
                Err(RunError::Refused(message)) if message == conflict => {
                    let refreshed = refresh(client, state)?;
                    settle_conflict(inner, client, session, state, &refreshed, local.epoch)?
                }
                published => {
                    published?;
                    TransferRun::Pushed
                }
            }
        }
        sesame_sync::flow::TransferChoice::Upload => {
            match decide_upload(state.head_revision(), refreshed.server.current_revision) {
                UploadDecision::Offer { .. } => {
                    let previous = state.head.clone();
                    let conflict = crate::sync::http::CallProblem::Conflict.message();
                    match upload(
                        inner,
                        client,
                        identity,
                        session,
                        state,
                        &refreshed,
                        UploadBase {
                            previous: previous.as_ref(),
                            expected_digest: None,
                        },
                    ) {
                        Err(RunError::Refused(message))
                            if message == conflict && !local.changed =>
                        {
                            take_the_winner(inner, client, session, state, local.epoch)?
                        }
                        Err(RunError::Refused(message)) if message == conflict => {
                            let refreshed = refresh(client, state)?;
                            settle_conflict(inner, client, session, state, &refreshed, local.epoch)?
                        }
                        published => {
                            published?;
                            TransferRun::Pushed
                        }
                    }
                }
                UploadDecision::Conflict { .. } => {
                    settle_conflict(inner, client, session, state, &refreshed, local.epoch)?
                }
            }
        }
        sesame_sync::flow::TransferChoice::Download { .. } => {
            let remote = fetch_remote(client, &refreshed)?;
            let (_bytes, payload) = decrypt_remote(session, &remote)?;
            pull_remote(
                inner,
                session,
                state,
                &refreshed,
                Pull {
                    remote: &remote,
                    payload,
                    replaces_changes: true,
                },
                local.epoch,
            )?;
            TransferRun::Pulled
        }
        sesame_sync::flow::TransferChoice::AlreadyCurrent => TransferRun::UpToDate,
    };
    post_checkpoint(inner, client, identity, state);
    let _ = write_meta(inner, unix_timestamp());
    Ok((run, refreshed.peer_confirmed_at))
}

pub(crate) fn sync_now(
    inner: &Inner,
    session: &VaultSession,
) -> Result<SyncRunStatus, SyncFailure> {
    let _run = inner
        .coordinator
        .begin_manual()
        .ok_or(SyncFailure::Internal)?;
    let locked = session
        .with_core(|core| Ok(core.is_locked()))
        .map_err(|_| SyncFailure::Locked)?;
    if locked {
        return Err(SyncFailure::Locked);
    }
    let vault_key = crate::sync::sealing::session_key(session)?;
    let mut state =
        match load_state(inner) {
            Ok(Some(state)) => state,
            Ok(None) => return Err(SyncFailure::NotEnrolled),
            Err(RunError::IdentityLost) => return Ok(status_from(
                inner,
                None,
                SyncOutcome::IdentityLost,
                Some(
                    "This phone's Sync identity can no longer be read. Leave Sync and join again."
                        .to_string(),
                ),
                None,
            )),
            Err(error) => return status_for_error(inner, None, &error, None),
        };
    let identity = match crate::sync::sealing::checked_identity(inner, &vault_key, &state) {
        Ok(Some(identity)) => identity,
        Ok(None) => {
            return Ok(status_from(
                inner,
                Some(&state),
                SyncOutcome::IdentityLost,
                Some("This phone has no Sync identity. Leave Sync and join again.".to_string()),
                None,
            ))
        }
        Err(SyncFailure::IdentityLost) => {
            if let Err(refusal) = require_joined_vault(session, &JoinedVault::load(inner, &state)) {
                return status_for_error(inner, Some(&state), &refusal, None);
            }
            return Ok(status_from(
                inner,
                Some(&state),
                SyncOutcome::IdentityLost,
                Some(
                    "This phone's Sync identity can no longer be read. Leave Sync and join again."
                        .to_string(),
                ),
                None,
            ));
        }
        Err(SyncFailure::KeysUnusable) => {
            if let Err(refusal) = require_joined_vault(session, &JoinedVault::load(inner, &state)) {
                return status_for_error(inner, Some(&state), &refusal, None);
            }
            return Ok(status_from(
                inner,
                Some(&state),
                SyncOutcome::KeysUnusable,
                Some(SYNC_KEYS_UNUSABLE_MESSAGE.to_string()),
                None,
            ));
        }
        Err(_) => return Err(SyncFailure::StorageFailed),
    };
    let client =
        match connect(inner) {
            Ok(client) => client,
            Err(SyncFailure::IdentityLost) => return Ok(status_from(
                inner,
                Some(&state),
                SyncOutcome::IdentityLost,
                Some(
                    "This phone's Sync identity can no longer be read. Leave Sync and join again."
                        .to_string(),
                ),
                None,
            )),
            Err(
                failure @ (SyncFailure::Offline | SyncFailure::TryLater | SyncFailure::LinkEnded),
            ) => return status_for_error(inner, Some(&state), &RunError::from(failure), None),
            Err(SyncFailure::Incompatible) => {
                return status_for_error(
                    inner,
                    Some(&state),
                    &RunError::Incompatible(
                        "This version of Sesame can no longer use Sync.".to_string(),
                    ),
                    None,
                )
            }
            Err(SyncFailure::NotConfigured) => return Err(SyncFailure::NotConfigured),
            Err(_) => {
                return status_for_error(
                    inner,
                    Some(&state),
                    &RunError::Refused("The Sync server refused the request.".to_string()),
                    None,
                )
            }
        };
    match run_transfer(inner, &client, session, &identity, &vault_key, &mut state) {
        Ok((run, peer_confirmed_at)) => {
            let outcome = match run {
                TransferRun::UpToDate => SyncOutcome::UpToDate,
                TransferRun::Pulled => SyncOutcome::Pulled,
                TransferRun::Pushed => SyncOutcome::Pushed,
                TransferRun::Conflict => SyncOutcome::Conflict,
            };
            Ok(status_from(
                inner,
                Some(&state),
                outcome,
                None,
                peer_confirmed_at,
            ))
        }
        Err(RunError::Storage(_)) => Err(SyncFailure::StorageFailed),
        Err(RunError::SyncedDataUnopenable) => Err(SyncFailure::SyncedDataUnopenable),
        Err(RunError::VaultChanged) => Err(SyncFailure::VaultChanged),
        Err(RunError::Invalid(_)) => Err(SyncFailure::Internal),
        Err(error) => {
            if error.leaves_evidence() {
                leave_evidence(inner, &client, &identity);
            }
            status_for_error(inner, Some(&state), &error, None)
        }
    }
}

pub(crate) fn leave_evidence(inner: &Inner, client: &Call, identity: &DeviceIdentity) {
    let Ok(raw) = client.get(PATH_STATE, MAX_RESPONSE_BYTES as i64) else {
        return;
    };
    let Ok(server) = serde_json::from_slice::<StateView>(&raw) else {
        return;
    };
    if server.device_state != "approved"
        || server.activated_epoch != server.vault_epoch
        || sesame_sync::rekey_journal::is_pending(&crate::sync::files::journal_path(&inner.dir))
    {
        return;
    }
    let Ok(Some(mut saved)) = load_state(inner) else {
        return;
    };
    let Ok(list) = saved.list() else {
        return;
    };
    if saved.activated_epoch != list.epoch() || server.vault_epoch != list.epoch() {
        return;
    }
    let now = unix_timestamp();
    let checkpoint = identity.sign_checkpoint(Checkpoint::observe(
        &list,
        saved.head.as_ref(),
        &saved.device_id,
        now,
    ));
    let Ok(body) = serde_json::to_vec(&sesame_sync::wire::CheckpointBody {
        checkpoint: &checkpoint,
    }) else {
        return;
    };
    if client
        .signed(
            identity,
            "POST",
            PATH_CHECKPOINTS,
            Some(body),
            MAX_RESPONSE_BYTES as i64,
        )
        .is_err()
    {
        return;
    }
    saved.last_checkpoint = Some(sesame_sync::state::PostedCheckpoint {
        device_list_index: checkpoint.device_list_index,
        header_revision: checkpoint.header_revision,
        at: now,
    });
    let _ = save_state(inner, &saved);
}
