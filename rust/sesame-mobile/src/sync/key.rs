use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_sync::engine::verify_package_for_removal;
use sesame_sync::identity::DeviceIdentity;
use sesame_sync::request::KeyPackageV3;
use sesame_sync::wire::{
    ActivateBody, PackageBody, MAX_RESPONSE_BYTES, PATH_ACTIVATE, PATH_KEY_PACKAGE,
};
use zeroize::{Zeroize, Zeroizing};

use crate::error::MobileError;
use crate::password::password_text;
use crate::presence::verify_master_password;
use crate::session::VaultSession;
use crate::sync::join::install_adopted_vault;
use crate::sync::link::connect;
use crate::sync::protector::load_identity;
use crate::sync::transfer::{
    digest_after_commit, load_state, refresh, run_failure, save_state, session_failure, Refreshed,
};
use crate::sync::{Inner, SyncFailure, SyncTakeKeyResult};

fn package_for(
    inner: &Inner,
    client: &crate::sync::http::Call,
    identity: &DeviceIdentity,
    state: &sesame_sync::state::SyncState,
    refreshed: &Refreshed,
) -> Result<KeyPackageV3, SyncFailure> {
    let epoch = refreshed.update.list.epoch();
    let raw = client
        .get(PATH_KEY_PACKAGE, MAX_RESPONSE_BYTES as i64)
        .map_err(|problem| inner.refused_to_failure(problem))?;
    let body: PackageBody = serde_json::from_slice(&raw).map_err(|_| SyncFailure::ServerRefused)?;
    let package = body.package;
    let sender = refreshed
        .update
        .list
        .member(&package.sender_device_id)
        .ok_or(SyncFailure::ServerRefused)?;
    package
        .verify(&sender.signing_key)
        .map_err(|_| SyncFailure::ServerRefused)?;
    if package.recipient_device_id != identity.device_id
        || package.vault_id != state.vault_id
        || package.vault_epoch != epoch
    {
        return Err(SyncFailure::ServerRefused);
    }
    verify_package_for_removal(&refreshed.update.entries, &package)
        .map_err(|_| SyncFailure::ServerRefused)?;
    Ok(package)
}

pub(crate) fn take_new_key(
    inner: &Inner,
    session: &VaultSession,
    master_password: &[u8],
) -> Result<SyncTakeKeyResult, SyncFailure> {
    let client = connect(inner)?;
    let identity = match load_identity(&inner.dir, &inner.protector)? {
        Some(identity) => identity,
        None => return Err(SyncFailure::IdentityLost),
    };
    let mut state = load_state(inner)
        .map_err(run_failure)?
        .ok_or(SyncFailure::NotEnrolled)?;
    let refreshed = refresh(&client, &state).map_err(run_failure)?;
    if refreshed.server.device_state != "approved" {
        return Err(SyncFailure::IdentityLost);
    }
    let list = &refreshed.update.list;
    let epoch = list.epoch();
    if refreshed.server.activated_epoch >= epoch {
        return Err(SyncFailure::ServerRefused);
    }
    let package = package_for(inner, &client, &identity, &state, &refreshed)?;
    let sealed = URL_SAFE_NO_PAD
        .decode(&package.ciphertext)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let mut opened = identity
        .open_key_package(&sealed, &state.vault_id, epoch)
        .map_err(|_| SyncFailure::ServerRefused)?;
    let key: [u8; 32] = opened
        .as_slice()
        .try_into()
        .map_err(|_| SyncFailure::ServerRefused)?;
    opened.zeroize();
    let secret = password_text(master_password).map_err(|_| SyncFailure::InvalidInput)?;
    let expected_epoch = session
        .with_core(|core| Ok(core.sync_epoch()))
        .map_err(|_| SyncFailure::Locked)?;
    let (kept_digest, recovery_kit) = session
        .with_core(|core| {
            core.require_sync_epoch(expected_epoch)?;
            let prepared = {
                let vault = core.vault_mut_for_sync()?;
                let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
                if payload.vault_id.as_deref() != Some(state.vault_id.as_str()) {
                    return Err(MobileError::SyncStale);
                }
                if !verify_master_password(vault, secret)? {
                    return Err(MobileError::PasswordIncorrect);
                }
                let payload = (*payload).clone();
                crate::sync::upgrade::recall(inner, vault);
                let changed = crate::sync::upgrade::vault_has_local_changes(&state, vault)
                    .map_err(|_| MobileError::Internal)?;
                let kept = if changed {
                    None
                } else {
                    Some(digest_after_commit(&payload).map_err(|_| MobileError::Internal)?)
                };
                let old_key = Zeroizing::new(
                    vault
                        .expose_vault_key(|current| Ok(*current))
                        .map_err(|_| MobileError::Internal)?,
                );
                let kit = install_adopted_vault(vault, key, payload, secret, None)?
                    .ok_or(MobileError::Internal)?;
                crate::sync::conflict::reseal_backups(
                    &sesame_sync::conflict_backup::backup_dir(&inner.dir),
                    vault,
                    &old_key,
                );
                (kept, kit)
            };
            core.finish_sync_adoption(expected_epoch)?;
            Ok(prepared)
        })
        .map_err(session_failure)?;
    let activation = serde_json::to_vec(&ActivateBody {
        package_digest: &package.digest(),
    })
    .map_err(|_| SyncFailure::Internal)?;
    client
        .signed(
            &identity,
            "POST",
            PATH_ACTIVATE,
            Some(activation),
            MAX_RESPONSE_BYTES as i64,
        )
        .map_err(|problem| inner.refused_to_failure(problem))?;
    state.entries = refreshed.update.entries.clone();
    state.activated_epoch = epoch;
    if let Some(digest) = kept_digest {
        state.payload_digest = digest;
    }
    save_state(inner, &state).map_err(run_failure)?;
    Ok(SyncTakeKeyResult {
        recovery_kit,
        vault_epoch: epoch,
    })
}
