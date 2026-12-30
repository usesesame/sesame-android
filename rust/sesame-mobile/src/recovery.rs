use std::io::Read;
use std::path::{Path, PathBuf};

use sesame_core::key_proof::{KeySettings, NewKeyWraps, SecretProof};
use sesame_core::storage::{
    recovery_replacement_ready, replace_recovery_kit_with, VaultKeyChoice,
    RECOVERY_REPLACEMENT_DELAY_SECS, WRONG_CURRENT_PASSWORD,
};
use sesame_core::types::CipherBlob;
use sesame_core::{atomic_replace, decrypt_bytes, encrypt_bytes, UnlockedVault};
use zeroize::Zeroizing;

use crate::error::{commit_error, MobileError};
use crate::password::password_text;
use crate::rotation::{ChangedMasterPassword, Refusal};
use crate::session::{SessionCore, VaultSession};

const REQUEST_FILE: &str = "recovery.request";
const MAX_REQUEST_BYTES: u64 = 1024;
const REQUEST_AAD: &[u8] = b"sesame:android:recovery-replacement:v1:";
pub(crate) const MINIMUM_WAIT_SECS: u64 = RECOVERY_REPLACEMENT_DELAY_SECS + 1;

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct RecoveryReplacementStatus {
    pub pending: bool,
    pub seconds_remaining: u64,
    pub ready: bool,
}

#[derive(Clone)]
pub(crate) struct BootClock {
    boot_id: String,
    seconds: u64,
}

impl BootClock {
    #[cfg(test)]
    pub(crate) fn at(seconds: u64) -> Self {
        Self {
            boot_id: "12345678-1234-1234-1234-123456789abc".into(),
            seconds,
        }
    }

    fn read() -> Result<Self, MobileError> {
        let boot_id = clock_text("/proc/sys/kernel/random/boot_id")?;
        Self::from_parts(&boot_id, boot_seconds()?)
    }

    fn from_parts(boot_id: &str, seconds: u64) -> Result<Self, MobileError> {
        let boot_id = boot_id.trim();
        if boot_id.len() != 36
            || !boot_id.bytes().enumerate().all(|(index, byte)| {
                if [8, 13, 18, 23].contains(&index) {
                    byte == b'-'
                } else {
                    byte.is_ascii_hexdigit()
                }
            })
        {
            return Err(MobileError::RecoveryClockUnavailable);
        }
        Ok(Self {
            boot_id: boot_id.to_string(),
            seconds,
        })
    }
}

#[cfg(all(
    any(target_os = "linux", target_os = "android"),
    target_pointer_width = "64"
))]
fn boot_seconds() -> Result<u64, MobileError> {
    use std::ffi::{c_int, c_long};
    const CLOCK_BOOTTIME: c_int = 7;

    #[repr(C)]
    struct Timespec {
        seconds: c_long,
        nanoseconds: c_long,
    }

    unsafe extern "C" {
        fn clock_gettime(clock: c_int, value: *mut Timespec) -> c_int;
    }

    let mut value = Timespec {
        seconds: 0,
        nanoseconds: 0,
    };
    if unsafe { clock_gettime(CLOCK_BOOTTIME, &mut value) } != 0
        || !(0..1_000_000_000).contains(&value.nanoseconds)
    {
        return Err(MobileError::RecoveryClockUnavailable);
    }
    u64::try_from(value.seconds).map_err(|_| MobileError::RecoveryClockUnavailable)
}

#[cfg(not(all(
    any(target_os = "linux", target_os = "android"),
    target_pointer_width = "64"
)))]
fn boot_seconds() -> Result<u64, MobileError> {
    Err(MobileError::RecoveryClockUnavailable)
}

fn clock_text(path: &str) -> Result<String, MobileError> {
    let mut text = String::new();
    std::fs::File::open(path)
        .and_then(|file| file.take(129).read_to_string(&mut text))
        .map_err(|_| MobileError::RecoveryClockUnavailable)?;
    if text.len() > 128 {
        return Err(MobileError::RecoveryClockUnavailable);
    }
    Ok(text)
}

fn request_path(vault: &UnlockedVault) -> Result<PathBuf, MobileError> {
    Ok(vault
        .path
        .parent()
        .ok_or(MobileError::Internal)?
        .join(REQUEST_FILE))
}

fn aad(vault: &UnlockedVault) -> Result<Vec<u8>, MobileError> {
    let id = vault.snapshot().vault_id.ok_or(MobileError::InvalidInput)?;
    Ok([REQUEST_AAD, id.as_bytes()].concat())
}

fn store(vault: &UnlockedVault, clock: &BootClock) -> Result<(), MobileError> {
    let plaintext = format!("{}\n{}", clock.boot_id, clock.seconds);
    let aad = aad(vault)?;
    let sealed = vault
        .expose_vault_key(|key| encrypt_bytes(key, plaintext.as_bytes(), &aad))
        .map_err(|_| MobileError::Internal)?;
    let bytes = format!("{}\n{}", sealed.nonce, sealed.ciphertext);
    atomic_replace(&request_path(vault)?, bytes.as_bytes()).map_err(|_| MobileError::StorageFailed)
}

fn read(vault: &UnlockedVault) -> Result<Option<BootClock>, MobileError> {
    let path = request_path(vault)?;
    let metadata = match std::fs::symlink_metadata(&path) {
        Ok(metadata) => metadata,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
        Err(_) => return Err(MobileError::StorageFailed),
    };
    if !metadata.is_file() || metadata.len() > MAX_REQUEST_BYTES {
        return Err(MobileError::RecoveryRequestInvalid);
    }
    let mut text = String::new();
    std::fs::File::open(path)
        .and_then(|file| file.take(MAX_REQUEST_BYTES + 1).read_to_string(&mut text))
        .map_err(|_| MobileError::RecoveryRequestInvalid)?;
    if text.len() as u64 > MAX_REQUEST_BYTES {
        return Err(MobileError::RecoveryRequestInvalid);
    }
    let (nonce, ciphertext) = text
        .split_once('\n')
        .ok_or(MobileError::RecoveryRequestInvalid)?;
    let sealed = CipherBlob {
        nonce: nonce.to_string(),
        ciphertext: ciphertext.to_string(),
    };
    let aad = aad(vault)?;
    let opened = vault
        .expose_vault_key(|key| decrypt_bytes(key, &sealed, &aad))
        .map_err(|_| MobileError::RecoveryRequestInvalid)?;
    let text = std::str::from_utf8(&opened).map_err(|_| MobileError::RecoveryRequestInvalid)?;
    let (boot_id, seconds) = text
        .split_once('\n')
        .ok_or(MobileError::RecoveryRequestInvalid)?;
    let seconds = seconds
        .parse::<u64>()
        .map_err(|_| MobileError::RecoveryRequestInvalid)?;
    let parsed =
        BootClock::from_parts(boot_id, seconds).map_err(|_| MobileError::RecoveryRequestInvalid)?;
    Ok(Some(parsed))
}

fn remove(path: &Path) -> Result<(), MobileError> {
    match std::fs::remove_file(path) {
        Ok(()) => Ok(()),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(()),
        Err(_) => Err(MobileError::StorageFailed),
    }
}

fn pending(vault: &UnlockedVault, clock: &BootClock) -> Result<Option<BootClock>, MobileError> {
    let Some(request) = read(vault)? else {
        return Ok(None);
    };
    if request.boot_id != clock.boot_id || clock.seconds < request.seconds {
        store(vault, clock)?;
        return Ok(Some(clock.clone()));
    }
    Ok(Some(request))
}

fn status(
    vault: &UnlockedVault,
    clock: &BootClock,
) -> Result<RecoveryReplacementStatus, MobileError> {
    let request = pending(vault, clock)?;
    let remaining = request.as_ref().map_or(0, |request| {
        MINIMUM_WAIT_SECS.saturating_sub(clock.seconds.saturating_sub(request.seconds))
    });
    Ok(RecoveryReplacementStatus {
        pending: request.is_some(),
        seconds_remaining: remaining,
        ready: request.is_some() && remaining == 0,
    })
}

fn replace_kit(
    vault: &mut UnlockedVault,
    password: &str,
    requested_at: u64,
    clock: &BootClock,
    choice: VaultKeyChoice,
) -> sesame_core::VaultResult<sesame_core::storage::VaultKeyRotation> {
    let proof = SecretProof::master_password(&KeySettings::of(vault), password)?;
    proof.require(vault, WRONG_CURRENT_PASSWORD)?;
    let wraps = NewKeyWraps::derive(password)?;
    replace_recovery_kit_with(
        vault,
        &proof,
        &wraps,
        requested_at,
        clock.seconds,
        true,
        choice,
    )
}

pub(crate) fn complete(
    vault: &mut UnlockedVault,
    clock: &BootClock,
    password: &[u8],
    choice: VaultKeyChoice,
) -> Result<ChangedMasterPassword, Refusal> {
    let request = pending(vault, clock)
        .map_err(Refusal::Other)?
        .ok_or(Refusal::Other(MobileError::RecoveryNotReady))?;
    if clock.seconds.saturating_sub(request.seconds) < MINIMUM_WAIT_SECS
        || !recovery_replacement_ready(request.seconds, clock.seconds)
    {
        return Err(Refusal::Other(MobileError::RecoveryNotReady));
    }
    let password = password_text(password).map_err(Refusal::Other)?;
    let path = request_path(vault).map_err(Refusal::Other)?;
    remove(&path).map_err(Refusal::Other)?;
    let rotation = replace_kit(vault, password, request.seconds, clock, choice);
    match rotation {
        Ok(rotation) => {
            let kit = Zeroizing::new(rotation.recovery_kit);
            Ok(ChangedMasterPassword {
                recovery_kit: kit.as_bytes().to_vec(),
                safety_copies_remaining: rotation
                    .backups_remaining
                    .map(|remaining| u32::try_from(remaining).unwrap_or(u32::MAX)),
            })
        }
        Err(message) => {
            store(vault, &request).map_err(Refusal::Other)?;
            if message == WRONG_CURRENT_PASSWORD {
                Err(Refusal::Credential(MobileError::PasswordIncorrect))
            } else {
                Err(Refusal::Other(commit_error(message)))
            }
        }
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn recovery_replacement_status(&self) -> Result<RecoveryReplacementStatus, MobileError> {
        self.with_core(|core| status(core.vault_ref()?, &BootClock::read()?))
    }

    pub fn request_recovery_replacement(&self) -> Result<RecoveryReplacementStatus, MobileError> {
        self.with_core(|core| {
            core.vault_ref()?;
            core.request_recovery_replacement(std::time::Instant::now(), &BootClock::read()?)
        })
    }

    pub fn cancel_recovery_replacement(&self) -> Result<(), MobileError> {
        self.with_core(|core| remove(&request_path(core.vault_ref()?)?))
    }

    pub fn complete_recovery_replacement(
        &self,
        master_password: Vec<u8>,
    ) -> Result<ChangedMasterPassword, MobileError> {
        let password = Zeroizing::new(master_password);
        self.with_core(|core| {
            core.vault_ref()?;
            core.complete_recovery_replacement(
                std::time::Instant::now(),
                &BootClock::read()?,
                &password,
            )
        })
    }
}

impl SessionCore {
    pub(crate) fn request_recovery_replacement(
        &self,
        now: std::time::Instant,
        clock: &BootClock,
    ) -> Result<RecoveryReplacementStatus, MobileError> {
        self.require_presence(now)?;
        let vault = self.vault_ref()?;
        if !vault.setup_complete {
            return Err(MobileError::SetupNotResumable);
        }
        if read(vault)?.is_none() {
            store(vault, clock)?;
        }
        status(vault, clock)
    }
}

#[cfg(test)]
mod tests;
