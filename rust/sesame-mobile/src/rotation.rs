use sesame_core::key_proof::{KeySettings, NewKeyWraps};
use sesame_core::storage::{
    commit_master_password_rotation, prove_rotation_credentials, RotationCredentials,
    VaultKeyChoice,
};
use sesame_core::UnlockedVault;
use zeroize::Zeroizing;

use crate::error::{commit_error, MobileError};
use crate::health::policy_for;
use crate::password::password_text;
use crate::session::VaultSession;

const MAX_RECOVERY_KIT_BYTES: usize = 256;
const WRONG_PASSWORD: &str = "Your current master password is not correct.";
const WRONG_KIT: &str = "That recovery kit is not correct.";
const KIT_REQUIRED: &str = "Enter your recovery kit to change the master password.";
const PASSWORD_REQUIRED: &str = "Enter your current master password to change it.";

#[derive(uniffi::Record)]
pub struct ChangedMasterPassword {
    pub recovery_kit: Vec<u8>,
    pub safety_copies_remaining: Option<u32>,
}

pub(crate) enum Refusal {
    Credential(MobileError),
    Other(MobileError),
}

fn optional_password(bytes: Option<&[u8]>) -> Result<Option<&str>, MobileError> {
    match bytes {
        None => Ok(None),
        Some([]) => Ok(None),
        Some(bytes) => password_text(bytes).map(Some),
    }
}

fn optional_kit(bytes: Option<&[u8]>) -> Result<Option<&str>, MobileError> {
    match bytes {
        None => Ok(None),
        Some(bytes) if bytes.len() > MAX_RECOVERY_KIT_BYTES => Err(MobileError::InvalidInput),
        Some(bytes) => std::str::from_utf8(bytes)
            .map(|text| Some(text).filter(|text| !text.trim().is_empty()))
            .map_err(|_| MobileError::InvalidInput),
    }
}

fn rotation_error(message: &str) -> Refusal {
    match message {
        WRONG_PASSWORD => Refusal::Credential(MobileError::PasswordIncorrect),
        WRONG_KIT => Refusal::Credential(MobileError::WrongRecoveryKit),
        KIT_REQUIRED => Refusal::Other(MobileError::RecoveryKitRequired),
        PASSWORD_REQUIRED => Refusal::Other(MobileError::CurrentPasswordRequired),
        _ => Refusal::Other(commit_error(message.to_string())),
    }
}

pub(crate) fn change(
    vault: &mut UnlockedVault,
    current_password: Option<&[u8]>,
    recovery_kit: Option<&[u8]>,
    new_password: &[u8],
    choice: VaultKeyChoice,
) -> Result<ChangedMasterPassword, Refusal> {
    let new_text = password_text(new_password).map_err(Refusal::Other)?;
    if let Some(rule) = policy_for(new_password)
        .map_err(Refusal::Other)?
        .failed_rule
    {
        return Err(Refusal::Other(MobileError::PolicyFailed { rule }));
    }
    let credentials = RotationCredentials {
        current_password: optional_password(current_password).map_err(Refusal::Other)?,
        recovery_kit: optional_kit(recovery_kit).map_err(Refusal::Other)?,
    };
    let proofs = prove_rotation_credentials(&KeySettings::of(vault), credentials, new_text)
        .map_err(|message| rotation_error(&message))?;
    proofs
        .confirm(vault)
        .map_err(|message| rotation_error(&message))?;
    let wraps = NewKeyWraps::derive(new_text).map_err(|message| rotation_error(&message))?;
    let rotation = commit_master_password_rotation(vault, &proofs, &wraps, choice)
        .map_err(|message| rotation_error(&message))?;
    let kit = Zeroizing::new(rotation.recovery_kit);
    Ok(ChangedMasterPassword {
        recovery_kit: kit.as_bytes().to_vec(),
        safety_copies_remaining: rotation
            .backups_remaining
            .map(|remaining| u32::try_from(remaining).unwrap_or(u32::MAX)),
    })
}

#[uniffi::export]
impl VaultSession {
    pub fn change_master_password(
        &self,
        current_password: Option<Vec<u8>>,
        recovery_kit: Option<Vec<u8>>,
        new_password: Vec<u8>,
    ) -> Result<ChangedMasterPassword, MobileError> {
        let current_password = current_password.map(Zeroizing::new);
        let recovery_kit = recovery_kit.map(Zeroizing::new);
        let new_password = Zeroizing::new(new_password);
        self.with_core(|core| {
            core.change_master_password(
                std::time::Instant::now(),
                current_password.as_deref().map(Vec::as_slice),
                recovery_kit.as_deref().map(Vec::as_slice),
                &new_password,
            )
        })
    }
}

#[cfg(test)]
mod tests;
