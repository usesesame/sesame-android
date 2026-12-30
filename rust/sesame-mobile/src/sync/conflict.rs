use std::path::{Path, PathBuf};

use sesame_core::types::VaultPayload;
use sesame_core::{unix_timestamp, UnlockedVault};
use sesame_sync::conflict_backup::{
    backup_dir, list, prune_counting, read_verified, write_verified, Side,
};
use sesame_sync::engine::open_label;
use sesame_sync::state::{payload_digest, SyncState};

use crate::error::MobileError;
use crate::session::VaultSession;
use crate::sync::link::connect;
use crate::sync::transfer::{
    decrypt_remote_payload, fetch_remote, load_state, mobile_error, refresh, require_active,
    require_joined_vault, run_failure, save_state, session_failure, upload, JoinedVault, Remote,
    RunError,
};
use crate::sync::{
    Inner, SyncConflictBackup, SyncConflictChoice, SyncConflictDetails, SyncConflictResolution,
    SyncConflictSide, SyncFailure, SyncRestoreResult,
};

const LOCAL_LABEL: &str = "This device";
const OTHER_LABEL: &str = "Another device";
const MAX_BACKUP_NAME: usize = 128;

pub(crate) struct WrittenBackups {
    pub(crate) local_digest: String,
    pub(crate) local_entries: u64,
    pub(crate) remote_entries: u64,
    pub(crate) remote_payload: VaultPayload,
    pub(crate) recovery_copies: Vec<String>,
    pub(crate) removed_old_copies: u32,
}

fn file_name_of(path: &std::path::Path) -> String {
    path.file_name()
        .map(|name| name.to_string_lossy().into_owned())
        .unwrap_or_default()
}

fn write_backups(
    inner: &Inner,
    session: &VaultSession,
    state: &SyncState,
    remote: &Remote,
) -> Result<WrittenBackups, RunError> {
    let directory = backup_dir(&inner.dir);
    let stamp = unix_timestamp().to_string();
    let local_revision = i64::try_from(state.head_revision()).unwrap_or(i64::MAX);
    let remote_revision = i64::try_from(remote.header.revision).unwrap_or(i64::MAX);
    session
        .with_core(|core| {
            crate::sync::files::require_writable(inner).map_err(|_| MobileError::StorageFailed)?;
            let vault = core.vault_ref()?;
            let local = vault.open_payload().map_err(|_| MobileError::Internal)?;
            let local_bytes = serde_json::to_vec(&*local).map_err(|_| MobileError::Internal)?;
            let local_digest = payload_digest(&local_bytes);
            let local_entries = local.entries.len() as u64;
            let (remote_bytes, remote_payload) = match decrypt_remote_payload(vault, remote) {
                Ok(opened) => opened,
                Err(refusal) => return Ok(Err(refusal)),
            };
            let remote_entries = remote_payload.entries.len() as u64;
            let local_path = write_verified(
                &directory,
                vault,
                Side::ThisDevice,
                local_revision,
                &local_bytes,
                &stamp,
            )
            .map_err(|_| MobileError::StorageFailed)?;
            let remote_path = write_verified(
                &directory,
                vault,
                Side::OtherDevice,
                remote_revision,
                &remote_bytes,
                &stamp,
            )
            .map_err(|_| MobileError::StorageFailed)?;
            let pruned = prune_counting(&directory, &[local_path.clone(), remote_path.clone()]);
            Ok(Ok(WrittenBackups {
                local_digest,
                local_entries,
                remote_entries,
                remote_payload,
                recovery_copies: vec![file_name_of(&local_path), file_name_of(&remote_path)],
                removed_old_copies: u32::try_from(pruned.removed).unwrap_or(u32::MAX),
            }))
        })
        .map_err(|error| match error {
            MobileError::StorageFailed => RunError::Storage(
                "Sesame could not write a recovery copy, so nothing was changed.".to_string(),
            ),
            other => mobile_error(other),
        })?
}

fn load_joined_state(inner: &Inner) -> Result<SyncState, SyncFailure> {
    load_state(inner)
        .map_err(run_failure)?
        .ok_or(SyncFailure::NotEnrolled)
}

fn require_unlocked(session: &VaultSession) -> Result<(), SyncFailure> {
    let locked = session
        .with_core(|core| Ok(core.is_locked()))
        .map_err(|_| SyncFailure::Locked)?;
    if locked {
        return Err(SyncFailure::Locked);
    }
    Ok(())
}

pub(crate) fn session_epoch(session: &VaultSession) -> Result<u64, SyncFailure> {
    session
        .with_core(|core| Ok(core.sync_epoch()))
        .map_err(|_| SyncFailure::Locked)
}

pub(crate) fn conflict_details(
    inner: &Inner,
    session: &VaultSession,
) -> Result<SyncConflictDetails, SyncFailure> {
    require_unlocked(session)?;
    let vault_key = crate::sync::sealing::session_key(session)?;
    let state = load_joined_state(inner)?;
    let client = connect(inner)?;
    let refreshed = refresh(&client, &state).map_err(run_failure)?;
    require_active(inner, &vault_key, &refreshed, &state).map_err(run_failure)?;
    let remote = fetch_remote(&client, &refreshed).map_err(run_failure)?;
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            let local = vault.open_payload().map_err(|_| MobileError::Internal)?;
            let (_, remote_payload) = match decrypt_remote_payload(vault, &remote) {
                Ok(opened) => opened,
                Err(refusal) => return Ok(Err(refusal)),
            };
            let label = refreshed
                .update
                .list
                .member(&remote.header.device_id)
                .and_then(|member| {
                    vault
                        .expose_vault_key(|key| {
                            Ok(open_label(
                                key,
                                &state.vault_id,
                                &member.device_id,
                                &member.sealed_label,
                            ))
                        })
                        .ok()
                        .flatten()
                })
                .unwrap_or_else(|| OTHER_LABEL.to_string());
            Ok(Ok(SyncConflictDetails {
                this_device: SyncConflictSide {
                    device_label: LOCAL_LABEL.to_string(),
                    revision: state.head_revision(),
                    changed_at: String::new(),
                    entry_count: local.entries.len() as u64,
                },
                other_device: SyncConflictSide {
                    device_label: label,
                    revision: remote.header.revision,
                    changed_at: remote.accepted_at.clone(),
                    entry_count: remote_payload.entries.len() as u64,
                },
            }))
        })
        .map_err(session_failure)?
        .map_err(run_failure)
}

pub(crate) fn resolve_conflict(
    inner: &Inner,
    session: &VaultSession,
    keep: SyncConflictChoice,
) -> Result<SyncConflictResolution, SyncFailure> {
    let _run = inner
        .coordinator
        .begin_manual()
        .ok_or(SyncFailure::Internal)?;
    require_unlocked(session)?;
    let vault_key = crate::sync::sealing::session_key(session)?;
    let mut state = load_joined_state(inner)?;
    let identity = match crate::sync::sealing::checked_identity(inner, &vault_key, &state) {
        Ok(Some(identity)) => identity,
        Ok(None) => return Err(SyncFailure::IdentityLost),
        Err(failure) => return Err(failure),
    };
    let client = connect(inner)?;
    let refreshed = refresh(&client, &state).map_err(run_failure)?;
    require_active(inner, &vault_key, &refreshed, &state).map_err(run_failure)?;
    if matches!(keep, SyncConflictChoice::ThisDevice)
        && crate::sync::transfer::new_kit_unconfirmed(inner)
    {
        return Err(SyncFailure::KeyChangeUnfinished);
    }
    let joined = JoinedVault::load(inner, &state);
    require_joined_vault(session, &joined).map_err(run_failure)?;
    let remote = fetch_remote(&client, &refreshed).map_err(run_failure)?;
    let expected_epoch = session_epoch(session)?;
    let written = write_backups(inner, session, &state, &remote).map_err(run_failure)?;
    match keep {
        SyncConflictChoice::ThisDevice => {
            let revision = upload(
                inner,
                &client,
                &identity,
                session,
                &mut state,
                &refreshed,
                crate::sync::transfer::UploadBase {
                    previous: Some(&remote.header),
                    expected_digest: Some(&written.local_digest),
                },
            )
            .map_err(run_failure)?;
            let vault_epoch = state
                .head
                .as_ref()
                .map_or(remote.header.vault_epoch, |header| header.vault_epoch);
            Ok(SyncConflictResolution {
                revision,
                vault_epoch,
                entry_count: written.local_entries,
                recovery_copies: written.recovery_copies,
                removed_old_copies: written.removed_old_copies,
            })
        }
        SyncConflictChoice::OtherDevice => {
            let digest = crate::sync::transfer::apply_remote(
                session,
                &joined,
                expected_epoch,
                written.remote_payload,
                None,
            )
            .map_err(run_failure)?;
            state.entries = refreshed.update.entries.clone();
            state.head = Some(remote.header.clone());
            state.payload_digest = digest;
            state.receipt = refreshed.update.receipt.clone();
            save_state(inner, &state).map_err(run_failure)?;
            Ok(SyncConflictResolution {
                revision: remote.header.revision,
                vault_epoch: remote.header.vault_epoch,
                entry_count: written.remote_entries,
                recovery_copies: written.recovery_copies,
                removed_old_copies: written.removed_old_copies,
            })
        }
    }
}

const SIDES: [(Side, &str); 2] = [
    (Side::ThisDevice, "this-device"),
    (Side::OtherDevice, "other-device"),
];

struct CopyName {
    side: Side,
    slug: &'static str,
    stamp: String,
    revision: i64,
}

fn parse_copy_name(name: &str) -> Option<CopyName> {
    let stem = name.strip_suffix(".sesame")?;
    SIDES.iter().find_map(|(side, slug)| {
        let (stamp, rest) = stem.split_once(&format!("-{slug}-"))?;
        let revision = rest.split('-').next()?.parse().ok()?;
        Some(CopyName {
            side: *side,
            slug,
            stamp: stamp.to_string(),
            revision,
        })
    })
}

fn copy_files(directory: &Path) -> Vec<PathBuf> {
    let Ok(entries) = std::fs::read_dir(directory) else {
        return Vec::new();
    };
    entries
        .flatten()
        .filter(|entry| entry.file_type().is_ok_and(|kind| kind.is_file()))
        .map(|entry| entry.path())
        .filter(|path| path.extension().and_then(|value| value.to_str()) == Some("sesame"))
        .collect()
}

fn unopenable(name: String) -> SyncConflictBackup {
    let parsed = parse_copy_name(&name);
    SyncConflictBackup {
        side: parsed
            .as_ref()
            .map(|copy| copy.slug.to_string())
            .unwrap_or_default(),
        revision: parsed
            .as_ref()
            .and_then(|copy| u64::try_from(copy.revision).ok())
            .unwrap_or(0),
        entry_count: 0,
        created_at: parsed.map(|copy| copy.stamp).unwrap_or_default(),
        readable: false,
        name,
    }
}

fn listing_with_key(directory: &Path, key: &[u8; 32]) -> Vec<SyncConflictBackup> {
    let mut found: Vec<SyncConflictBackup> = list(directory, key)
        .into_iter()
        .map(|entry| SyncConflictBackup {
            name: entry.file_name,
            side: entry.side,
            revision: u64::try_from(entry.revision).unwrap_or(0),
            entry_count: entry.entry_count as u64,
            created_at: entry.created_at,
            readable: true,
        })
        .collect();
    for path in copy_files(directory) {
        let name = file_name_of(&path);
        if !found.iter().any(|listed| listed.name == name) {
            found.push(unopenable(name));
        }
    }
    found.sort_by(|left, right| {
        right
            .created_at
            .cmp(&left.created_at)
            .then_with(|| left.name.cmp(&right.name))
    });
    found
}

pub(crate) fn reseal_backups(directory: &Path, vault: &UnlockedVault, old_key: &[u8; 32]) -> bool {
    let mut complete = true;
    for path in copy_files(directory) {
        let Some(name) = parse_copy_name(&file_name_of(&path)) else {
            continue;
        };
        let Ok(recovered) = read_verified(&path, old_key) else {
            continue;
        };
        let resealed = write_verified(
            directory,
            vault,
            name.side,
            recovered.revision,
            recovered.payload.bytes(),
            &name.stamp,
        );
        match resealed {
            Ok(_) => {
                let _ = std::fs::remove_file(&path);
            }
            Err(_) => complete = false,
        }
    }
    complete
}

pub(crate) fn list_backups(
    inner: &Inner,
    session: &VaultSession,
) -> Result<Vec<SyncConflictBackup>, SyncFailure> {
    require_unlocked(session)?;
    let directory = backup_dir(&inner.dir);
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            crate::sync::reseal::finish(inner, vault);
            vault
                .expose_vault_key(|key| Ok(listing_with_key(&directory, key)))
                .map_err(|_| MobileError::Internal)
        })
        .map_err(session_failure)
}

fn valid_backup_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= MAX_BACKUP_NAME
        && !name.contains(['/', '\\', ':'])
        && !name.contains("..")
        && name.ends_with(".sesame")
}

pub(crate) fn restore_backup(
    inner: &Inner,
    session: &VaultSession,
    name: &str,
) -> Result<SyncRestoreResult, SyncFailure> {
    if !valid_backup_name(name) {
        return Err(SyncFailure::InvalidInput);
    }
    require_unlocked(session)?;
    let directory = backup_dir(&inner.dir);
    let path = directory.join(name);
    let expected_epoch = session_epoch(session)?;
    let (revision, entry_count) = session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            let (revision, entry_count, payload) = {
                let vault = core.vault_mut_for_sync()?;
                let contents = vault
                    .expose_vault_key(|key| read_verified(&path, key))
                    .map_err(|_| MobileError::StorageFailed)?;
                let payload = contents.payload.payload().clone();
                let entry_count = payload.entries.len() as u64;
                let current = vault.open_payload().map_err(|_| MobileError::Internal)?;
                let current_bytes =
                    serde_json::to_vec(&*current).map_err(|_| MobileError::Internal)?;
                let written = write_verified(
                    &directory,
                    vault,
                    Side::ThisDevice,
                    contents.revision,
                    &current_bytes,
                    &unix_timestamp().to_string(),
                )
                .map_err(|_| MobileError::StorageFailed)?;
                let _ = prune_counting(&directory, &[written]);
                (
                    u64::try_from(contents.revision).unwrap_or(0),
                    entry_count,
                    payload,
                )
            };
            core.sync_commit_payload(expected_epoch, payload)?;
            Ok((revision, entry_count))
        })
        .map_err(session_failure)?;
    if let Some(mut synced) = load_state(inner).map_err(run_failure)? {
        synced.payload_digest.clear();
        save_state(inner, &synced).map_err(run_failure)?;
    }
    Ok(SyncRestoreResult {
        revision,
        entry_count,
    })
}
