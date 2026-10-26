use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::TaggedItem;
use sesame_core::{fill_secret, UnlockedVault};
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::password::password_text;
use crate::site::site_of;
use crate::target::{CanonicalTarget, FillTarget};

const TICKET_LIFETIME: Duration = Duration::from_secs(120);
const MAX_PENDING_TICKETS: usize = 8;
const TICKET_BYTES: usize = 16;
const FIRST_EPOCH: u64 = 1;

#[derive(uniffi::Record)]
pub struct LoginSummary {
    pub id: String,
    pub title: String,
    pub username: String,
    pub site: String,
}

#[derive(uniffi::Record)]
pub struct ReleasedLogin {
    pub username: Vec<u8>,
    pub password: Vec<u8>,
}

struct PendingRelease {
    epoch: u64,
    item_id: String,
    revision: u32,
    target: CanonicalTarget,
    deadline: Instant,
}

pub(crate) struct SessionCore {
    vault: Option<UnlockedVault>,
    epoch: u64,
    pending: HashMap<String, PendingRelease>,
}

fn new_ticket() -> Result<String, MobileError> {
    let mut bytes = [0_u8; TICKET_BYTES];
    fill_secret(&mut bytes).map_err(|_| MobileError::Internal)?;
    Ok(bytes.iter().map(|byte| format!("{byte:02x}")).collect())
}

fn login_revision(vault: &UnlockedVault, item_id: &str) -> Option<u32> {
    let item = vault.open_item(item_id).ok()?;
    match &*item {
        TaggedItem::Login(entry) => Some(entry.revision),
        _ => None,
    }
}

impl SessionCore {
    pub(crate) fn open(path: &str, master_password: &[u8]) -> Result<Self, MobileError> {
        let secret = password_text(master_password)?;
        let path = PathBuf::from(path);
        let bytes = VaultLoader::read_bytes(&path).map_err(|_| MobileError::UnlockFailed)?;
        let opened = VaultLoader::load(&bytes, Credential::MasterPassword(secret))
            .map_err(|_| MobileError::UnlockFailed)?;
        drop(bytes);
        let vault =
            UnlockedVault::from_opened(path, &opened).map_err(|_| MobileError::UnlockFailed)?;
        drop(opened);
        Ok(Self {
            vault: Some(vault),
            epoch: FIRST_EPOCH,
            pending: HashMap::new(),
        })
    }

    pub(crate) fn is_locked(&self) -> bool {
        self.vault.is_none()
    }

    fn vault(&self) -> Result<&UnlockedVault, MobileError> {
        self.vault.as_ref().ok_or(MobileError::Locked)
    }

    pub(crate) fn vault_name(&self) -> Result<String, MobileError> {
        Ok(self.vault()?.snapshot().vault_name)
    }

    pub(crate) fn logins(&self) -> Result<Vec<LoginSummary>, MobileError> {
        let vault = self.vault()?;
        let mut logins = Vec::new();
        for summary in vault.snapshot().entries {
            let item = vault
                .open_item(&summary.id)
                .map_err(|_| MobileError::Internal)?;
            if let TaggedItem::Login(entry) = &*item {
                logins.push(LoginSummary {
                    id: entry.id.clone(),
                    title: entry.title.clone(),
                    username: entry.username.clone(),
                    site: site_of(&entry.url),
                });
            }
        }
        logins.sort_by_cached_key(|login| (login.title.to_lowercase(), login.id.clone()));
        Ok(logins)
    }

    pub(crate) fn begin_release(
        &mut self,
        now: Instant,
        item_id: &str,
        target: &FillTarget,
    ) -> Result<String, MobileError> {
        let vault = self.vault.as_ref().ok_or(MobileError::Locked)?;
        let target = CanonicalTarget::new(target).ok_or(MobileError::InvalidInput)?;
        let revision = login_revision(vault, item_id).ok_or(MobileError::ItemNotFound)?;
        self.pending.retain(|_, pending| pending.deadline > now);
        if self.pending.len() >= MAX_PENDING_TICKETS {
            return Err(MobileError::TooManyPendingReleases);
        }
        let deadline = now
            .checked_add(TICKET_LIFETIME)
            .ok_or(MobileError::Internal)?;
        let ticket = new_ticket()?;
        if self.pending.contains_key(&ticket) {
            return Err(MobileError::Internal);
        }
        self.pending.insert(
            ticket.clone(),
            PendingRelease {
                epoch: self.epoch,
                item_id: item_id.to_string(),
                revision,
                target,
                deadline,
            },
        );
        Ok(ticket)
    }

    pub(crate) fn redeem(
        &mut self,
        now: Instant,
        ticket: &str,
        target: &FillTarget,
    ) -> Result<ReleasedLogin, MobileError> {
        let vault = self.vault.as_ref().ok_or(MobileError::Locked)?;
        let pending = self
            .pending
            .remove(ticket)
            .ok_or(MobileError::ReleaseRefused)?;
        let presented = CanonicalTarget::new(target).ok_or(MobileError::ReleaseRefused)?;
        if now >= pending.deadline || pending.epoch != self.epoch || pending.target != presented {
            return Err(MobileError::ReleaseRefused);
        }
        let item = vault
            .open_item(&pending.item_id)
            .map_err(|_| MobileError::ReleaseRefused)?;
        match &*item {
            TaggedItem::Login(entry) if entry.revision == pending.revision => Ok(ReleasedLogin {
                username: entry.username.as_bytes().to_vec(),
                password: entry.password.as_bytes().to_vec(),
            }),
            _ => Err(MobileError::ReleaseRefused),
        }
    }

    pub(crate) fn cancel(&mut self, ticket: &str) {
        self.pending.remove(ticket);
    }

    pub(crate) fn lock(&mut self) {
        self.vault = None;
        self.epoch = self.epoch.wrapping_add(1);
        self.pending.clear();
    }
}

#[derive(uniffi::Object)]
pub struct VaultSession {
    core: Mutex<SessionCore>,
}

impl VaultSession {
    fn with_core<T>(
        &self,
        operation: impl FnOnce(&mut SessionCore) -> Result<T, MobileError>,
    ) -> Result<T, MobileError> {
        let mut core = self.core.lock().map_err(|_| MobileError::Internal)?;
        operation(&mut core)
    }
}

#[uniffi::export]
impl VaultSession {
    #[uniffi::constructor]
    pub fn unlock(path: String, master_password: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        let master_password = Zeroizing::new(master_password);
        let core = SessionCore::open(&path, &master_password)?;
        Ok(Arc::new(Self {
            core: Mutex::new(core),
        }))
    }

    pub fn is_locked(&self) -> bool {
        self.core.lock().map_or(true, |core| core.is_locked())
    }

    pub fn vault_name(&self) -> Result<String, MobileError> {
        self.with_core(|core| core.vault_name())
    }

    pub fn logins(&self) -> Result<Vec<LoginSummary>, MobileError> {
        self.with_core(|core| core.logins())
    }

    pub fn begin_release(
        &self,
        item_id: String,
        target: FillTarget,
    ) -> Result<String, MobileError> {
        self.with_core(|core| core.begin_release(Instant::now(), &item_id, &target))
    }

    pub fn redeem(&self, ticket: String, target: FillTarget) -> Result<ReleasedLogin, MobileError> {
        self.with_core(|core| core.redeem(Instant::now(), &ticket, &target))
    }

    pub fn cancel(&self, ticket: String) {
        self.core
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .cancel(&ticket);
    }

    pub fn lock(&self) {
        self.core
            .lock()
            .unwrap_or_else(PoisonError::into_inner)
            .lock();
    }
}

#[cfg(test)]
mod tests;
