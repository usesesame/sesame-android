use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::fill_secret;
use sesame_sync::engine::remove_entry;
use sesame_sync::request::KeyPackageV3;
use sesame_sync::wire::{RemoveBody, MAX_RESPONSE_BYTES, PATH_DEVICES_REMOVE};
use zeroize::Zeroize;

use crate::error::MobileError;
use crate::password::password_text;
use crate::presence::verify_master_password;
use crate::session::VaultSession;
use crate::sync::files::{remove_identity, remove_state};
use crate::sync::http::CallProblem;
use crate::sync::link::connect;
use crate::sync::transfer::refresh_history;
use crate::sync::{files, Inner, SyncFailure};

fn failure(inner: &Inner, problem: CallProblem) -> SyncFailure {
    inner.refused_to_failure(problem)
}

pub(crate) fn survivor_packages(
    identity: &sesame_sync::identity::DeviceIdentity,
    list: &sesame_sync::devicelist::DeviceList,
    vault_id: &str,
    new_key: &[u8; 32],
    epoch: u64,
    entry_digest: &str,
) -> Result<Vec<KeyPackageV3>, SyncFailure> {
    let mut packages = Vec::new();
    for member in list.current() {
        if member.device_id == identity.device_id {
            continue;
        }
        let recipient = URL_SAFE_NO_PAD
            .decode(&member.package_key)
            .map_err(|_| SyncFailure::ServerRefused)?;
        let sealed = sesame_sync::keys::seal_for_recipient(new_key, &recipient, vault_id, epoch)
            .map_err(|_| SyncFailure::ServerRefused)?;
        packages.push(identity.sign_key_package(KeyPackageV3 {
            vault_id: vault_id.to_string(),
            sender_device_id: identity.device_id.clone(),
            recipient_device_id: member.device_id.clone(),
            vault_epoch: epoch,
            entry_digest: entry_digest.to_string(),
            ciphertext: URL_SAFE_NO_PAD.encode(sealed),
            signature: String::new(),
        }));
    }
    Ok(packages)
}

fn verified_vault_id(
    session: &VaultSession,
    master_password: &[u8],
) -> Result<String, SyncFailure> {
    let secret = password_text(master_password).map_err(|_| SyncFailure::InvalidInput)?;
    session
        .with_core(|core| {
            let vault = core.vault_ref()?;
            if !verify_master_password(vault, secret)? {
                return Err(MobileError::PasswordIncorrect);
            }
            let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
            payload.vault_id.clone().ok_or(MobileError::SyncStale)
        })
        .map_err(|error| match error {
            MobileError::PasswordIncorrect => SyncFailure::InvalidInput,
            MobileError::Locked => SyncFailure::Locked,
            _ => SyncFailure::StorageFailed,
        })
}

fn forget_local(inner: &Inner) -> bool {
    let journal_removed = files::remove_journal(&inner.dir).is_ok();
    let state_removed = remove_state(&inner.dir).is_ok();
    journal_removed && state_removed && remove_identity(&inner.dir).is_ok()
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Departure {
    NotJoined,
    LocalOnly,
    ServerKnows,
}

pub(crate) fn leave(
    inner: &Inner,
    session: &VaultSession,
    master_password: &[u8],
) -> Result<bool, SyncFailure> {
    depart(inner, session, master_password).map(|(_, forgotten)| forgotten)
}

pub(crate) fn depart(
    inner: &Inner,
    session: &VaultSession,
    master_password: &[u8],
) -> Result<(Departure, bool), SyncFailure> {
    let state = match crate::sync::transfer::load_join_state(inner)? {
        Some(state) => state,
        None => return Ok((Departure::NotJoined, forget_local(inner))),
    };
    if state.pending_join.is_some() {
        crate::sync::join::verify_password(session, master_password)?;
        return Ok((Departure::LocalOnly, forget_local(inner)));
    }
    let vault_key = crate::sync::sealing::session_key(session)?;
    let identity = match crate::sync::sealing::checked_identity(inner, &vault_key, &state) {
        Err(SyncFailure::KeysUnusable) => {
            crate::sync::join::verify_password(session, master_password)?;
            return Ok((Departure::LocalOnly, forget_local(inner)));
        }
        Err(failure) => return Err(failure),
        Ok(Some(identity)) => identity,
        Ok(None) => {
            let _ = forget_local(inner);
            return Ok((Departure::LocalOnly, true));
        }
    };
    if verified_vault_id(session, master_password)? != state.vault_id {
        return Err(SyncFailure::InvalidInput);
    }
    let client = connect(inner)?;
    let refreshed = match refresh_history(&client, &state) {
        Ok(refreshed) => refreshed,
        Err(crate::sync::transfer::RunError::Removed(_)) => {
            let _ = forget_local(inner);
            return Ok((Departure::ServerKnows, true));
        }
        Err(crate::sync::transfer::RunError::Offline) => return Err(SyncFailure::Offline),
        Err(crate::sync::transfer::RunError::IdentityLost) => {
            return Err(SyncFailure::IdentityLost)
        }
        Err(_) => return Err(SyncFailure::ServerRefused),
    };
    let current = refreshed
        .update
        .list
        .member(&state.device_id)
        .is_some_and(|member| member.removed_index == 0);
    if refreshed.server.device_state != "approved" || !current {
        let _ = forget_local(inner);
        return Ok((Departure::ServerKnows, true));
    }
    let list = &refreshed.update.list;
    if state.activated_epoch != list.epoch() {
        return Err(SyncFailure::ServerRefused);
    }
    let entry = remove_entry(&identity, list, &identity.device_id)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let mut new_key = [0u8; 32];
    fill_secret(&mut new_key).map_err(|_| SyncFailure::Internal)?;
    let packages = survivor_packages(
        &identity,
        list,
        &state.vault_id,
        &new_key,
        entry.epoch_after,
        &entry.digest(),
    );
    new_key.zeroize();
    let packages = packages?;
    let body = serde_json::to_vec(&RemoveBody {
        entry: &entry,
        packages: &packages,
    })
    .map_err(|_| SyncFailure::Internal)?;
    let result = client.signed(
        &identity,
        "POST",
        PATH_DEVICES_REMOVE,
        Some(body),
        MAX_RESPONSE_BYTES as i64,
    );
    match result {
        Ok(_) => Ok((Departure::ServerKnows, forget_local(inner))),
        Err(CallProblem::Removed) => {
            let _ = forget_local(inner);
            Ok((Departure::ServerKnows, true))
        }
        Err(problem) => Err(failure(inner, problem)),
    }
}
