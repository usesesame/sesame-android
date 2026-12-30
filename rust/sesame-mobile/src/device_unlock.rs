use std::path::Path;
use std::time::Instant;

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::{CipherBlob, KdfParams};
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::session::{unlock_file, unlock_refusal, SessionCore};

const VAULT_KEY_BYTES: usize = 32;

fn credentials(
    kdf: &KdfParams,
    key_wrap: &CipherBlob,
    recovery_kdf: Option<&KdfParams>,
    recovery_wrap: Option<&CipherBlob>,
) -> Result<Vec<u8>, MobileError> {
    serde_json::to_vec(&(kdf, key_wrap, recovery_kdf, recovery_wrap))
        .map_err(|_| MobileError::Internal)
}

impl SessionCore {
    pub(crate) fn device_unlock_key(
        &mut self,
        now: Instant,
        master_password: &[u8],
    ) -> Result<Vec<u8>, MobileError> {
        if !self.setup_complete()? {
            return Err(MobileError::InvalidInput);
        }
        self.grant_presence(now, master_password)?;
        let vault = self.vault_ref()?;
        let made_with = credentials(
            &vault.kdf,
            &vault.key_wrap,
            vault.recovery_kdf.as_ref(),
            vault.recovery_wrap.as_ref(),
        )?;
        vault
            .expose_vault_key(|key| {
                let mut unlock_key = Vec::with_capacity(VAULT_KEY_BYTES + made_with.len());
                unlock_key.extend_from_slice(key);
                unlock_key.extend_from_slice(&made_with);
                Ok(unlock_key)
            })
            .map_err(|_| MobileError::Internal)
    }

    pub(crate) fn open_with_device_key(
        path: &str,
        unlock_key: &[u8],
        sync: Option<&crate::sync::Inner>,
    ) -> Result<Self, MobileError> {
        let path = Path::new(path);
        let (key, made_with) = unlock_key
            .split_first_chunk::<VAULT_KEY_BYTES>()
            .ok_or(MobileError::DeviceKeyStale)?;
        let key = Zeroizing::new(*key);
        let file = VaultLoader::read_bytes(path)
            .and_then(|bytes| VaultLoader::parse(&bytes))
            .map_err(|failure| unlock_refusal(failure, MobileError::UnlockFailed))?;
        let current = credentials(
            &file.kdf,
            &file.key_wrap,
            file.recovery_kdf.as_ref(),
            file.recovery_wrap.as_ref(),
        )?;
        if made_with != current {
            return Err(MobileError::DeviceKeyStale);
        }
        let vault = unlock_file(
            path,
            Credential::VaultKey(&key),
            MobileError::DeviceKeyStale,
            sync,
        )?;
        Self::from_vault(vault)
    }
}

#[cfg(test)]
mod tests;
