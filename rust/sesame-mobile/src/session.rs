use std::cmp::Reverse;
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use sesame_core::loader::{Credential, LoadFailure, VaultLoader};
use sesame_core::pending_import::PendingImport;
use sesame_core::record_store::OpenedPayload;
use sesame_core::storage::{commit_payload_change, persist_session};
use sesame_core::types::{Folder, MatchRule, TaggedItem, VaultEntry, VaultPayload};
use sesame_core::{fill_secret, UnlockedVault};
use zeroize::Zeroizing;

use crate::app_match::AppNames;
use crate::backups::PendingRestore;
use crate::codes::{self, CodeSummary, CurrentCode};
use crate::detail::{self, ItemDetail};
use crate::error::{commit_error, MobileError};
use crate::health::{self, HealthReport};
use crate::origin::{login_match, whole_site_would_match, NormalizedOrigin, MAX_MATCHING_LOGINS};
use crate::password::password_text;
use crate::presence::{verify_master_password, Presence};
use crate::rotation::{self, ChangedMasterPassword, Refusal};
use crate::search::{Home, ItemKind, ItemSummary, SearchIndex};
use crate::setup;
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
    pub likely: bool,
}

fn username_to_fill(entry: &VaultEntry) -> &str {
    if entry.username.is_empty() {
        &entry.email
    } else {
        &entry.username
    }
}

fn login_summary(entry: &VaultEntry, likely: bool) -> LoginSummary {
    LoginSummary {
        id: entry.id.clone(),
        title: entry.title.clone(),
        username: username_to_fill(entry).to_owned(),
        site: site_of(&entry.url),
        likely,
    }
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
    index: Option<SearchIndex>,
    epoch: u64,
    pending: HashMap<String, PendingRelease>,
    presence: Presence,
    pub(crate) pending_restore: Option<PendingRestore>,
    pub(crate) pending_import: Option<PendingImport>,
    pub(crate) sync: Option<Arc<crate::sync::Inner>>,
}

fn new_ticket() -> Result<String, MobileError> {
    let mut bytes = [0_u8; TICKET_BYTES];
    fill_secret(&mut bytes).map_err(|_| MobileError::Internal)?;
    Ok(bytes.iter().map(|byte| format!("{byte:02x}")).collect())
}

fn login_fillable_for(entry: &VaultEntry, origin: Option<&NormalizedOrigin>) -> bool {
    match origin {
        Some(origin) => login_match(entry, origin).is_some(),
        None => entry.match_rule != MatchRule::Never,
    }
}

fn login_allowed_for(
    vault: &UnlockedVault,
    item_id: &str,
    origin: Option<&NormalizedOrigin>,
) -> bool {
    vault
        .open_item(item_id)
        .ok()
        .is_some_and(|item| match &*item {
            TaggedItem::Login(entry) => login_fillable_for(entry, origin),
            _ => false,
        })
}

fn login_revision(vault: &UnlockedVault, item_id: &str) -> Option<u32> {
    let item = vault.open_item(item_id).ok()?;
    match &*item {
        TaggedItem::Login(entry) => Some(entry.revision),
        _ => None,
    }
}

#[cfg(any(test, feature = "fixtures"))]
pub(crate) fn open_vault(
    path: &Path,
    master_password: &[u8],
) -> Result<UnlockedVault, MobileError> {
    let secret = password_text(master_password)?;
    unlock_file(
        path,
        Credential::MasterPassword(secret),
        MobileError::UnlockFailed,
        None,
    )
}

pub(crate) fn unlock_refusal(failure: LoadFailure, refused: MobileError) -> MobileError {
    match failure {
        LoadFailure::NewerFormat { .. } => MobileError::VaultNewerFormat,
        LoadFailure::InvalidStructure
        | LoadFailure::Authentication
        | LoadFailure::RecoveryRequired { .. }
        | LoadFailure::UnsupportedFormat { .. }
        | LoadFailure::UnsafeKdf
        | LoadFailure::SizeLimit => MobileError::VaultDamaged,
        LoadFailure::LocalIo => MobileError::VaultUnreadable,
        LoadFailure::WrongPassword | LoadFailure::WrongRecoveryKit | LoadFailure::WrongSecret => {
            refused
        }
    }
}

#[cfg(test)]
thread_local! {
    pub(crate) static INDEXING_FAILS: std::cell::Cell<bool> = const { std::cell::Cell::new(false) };
}

fn index_vault(
    path: PathBuf,
    opened: &sesame_core::api::OpenedVault,
) -> Result<UnlockedVault, MobileError> {
    #[cfg(test)]
    let built = if INDEXING_FAILS.with(std::cell::Cell::get) {
        Err("The test made indexing fail.".to_string())
    } else {
        UnlockedVault::from_opened(path, opened)
    };
    #[cfg(not(test))]
    let built = UnlockedVault::from_opened(path, opened);
    built.map_err(|_| MobileError::VaultDamaged)
}

fn save_format_upgrade(vault: &mut UnlockedVault) -> Result<(), MobileError> {
    let before = vault
        .open_payload()
        .map_err(|_| MobileError::UnlockFailed)?
        .revision;
    let vault_id = vault.snapshot().vault_id.clone();
    persist_session(vault).map_err(|_| MobileError::UpgradeNotSaved)?;
    let after = vault
        .open_payload()
        .map_err(|_| MobileError::Internal)?
        .revision;
    crate::backups::carry_baseline(&vault.path, vault_id.as_deref(), before, after);
    Ok(())
}

pub(crate) fn unlock_file(
    path: &Path,
    credential: Credential<'_>,
    refused: MobileError,
    sync: Option<&crate::sync::Inner>,
) -> Result<UnlockedVault, MobileError> {
    let bytes = VaultLoader::read_bytes(path)
        .map_err(|failure| unlock_refusal(failure, MobileError::UnlockFailed))?;
    let file = VaultLoader::parse(&bytes)
        .map_err(|failure| unlock_refusal(failure, MobileError::UnlockFailed))?;
    drop(bytes);
    let opened =
        VaultLoader::open(&file, credential).map_err(|failure| unlock_refusal(failure, refused))?;
    let mut vault = index_vault(path.to_path_buf(), &opened)?;
    crate::sync::upgrade::remember(&mut vault, &file, &opened);
    drop(file);
    if let Some(inner) = sync {
        crate::sync::upgrade::record(inner, &mut vault);
    }
    if opened.migrated && vault.setup_complete {
        save_format_upgrade(&mut vault)?;
    }
    drop(opened);
    if let Some(inner) = sync {
        crate::sync::upgrade::settle_after_unlock(inner, &mut vault);
        crate::sync::sealing::after_unlock(inner, &vault);
        crate::sync::reseal::finish(inner, &vault);
    }
    Ok(vault)
}

impl SessionCore {
    pub(crate) fn open(path: &str, master_password: &[u8]) -> Result<Self, MobileError> {
        Self::open_at(Instant::now(), path, master_password)
    }

    pub(crate) fn open_at(
        now: Instant,
        path: &str,
        master_password: &[u8],
    ) -> Result<Self, MobileError> {
        Self::open_with_sync(now, path, master_password, None)
    }

    pub(crate) fn open_with_sync(
        now: Instant,
        path: &str,
        master_password: &[u8],
        sync: Option<&crate::sync::Inner>,
    ) -> Result<Self, MobileError> {
        let secret = password_text(master_password)?;
        let vault = unlock_file(
            &PathBuf::from(path),
            Credential::MasterPassword(secret),
            MobileError::UnlockFailed,
            sync,
        )?;
        Self::from_vault_at(now, vault)
    }

    pub(crate) fn open_recovery(
        path: &str,
        recovery_kit: &[u8],
        sync: Option<&crate::sync::Inner>,
    ) -> Result<Self, MobileError> {
        if recovery_kit.is_empty() || recovery_kit.len() > 256 {
            return Err(MobileError::InvalidInput);
        }
        let text = std::str::from_utf8(recovery_kit).map_err(|_| MobileError::InvalidInput)?;
        let vault = unlock_file(
            Path::new(path),
            Credential::RecoveryKit(text),
            MobileError::WrongRecoveryKit,
            sync,
        )?;
        let mut core = Self::from_vault(vault)?;
        core.presence.revoke();
        Ok(core)
    }

    pub(crate) fn from_vault(vault: UnlockedVault) -> Result<Self, MobileError> {
        Self::from_vault_at(Instant::now(), vault)
    }

    fn from_vault_at(now: Instant, vault: UnlockedVault) -> Result<Self, MobileError> {
        let index = SearchIndex::from_vault(&vault)?;
        let mut presence = Presence::default();
        presence.grant(now, FIRST_EPOCH)?;
        Ok(Self {
            vault: Some(vault),
            index: Some(index),
            epoch: FIRST_EPOCH,
            pending: HashMap::new(),
            presence,
            pending_restore: None,
            pending_import: None,
            sync: None,
        })
    }

    pub(crate) fn is_locked(&self) -> bool {
        self.vault.is_none()
    }

    fn vault(&self) -> Result<&UnlockedVault, MobileError> {
        self.vault.as_ref().ok_or(MobileError::Locked)
    }

    pub(crate) fn vault_ref(&self) -> Result<&UnlockedVault, MobileError> {
        self.vault()
    }

    pub(crate) fn require_presence(&self, now: Instant) -> Result<(), MobileError> {
        self.vault()?;
        self.presence.require(now, self.epoch)
    }

    pub(crate) fn complete_recovery_replacement(
        &mut self,
        now: Instant,
        clock: &crate::recovery::BootClock,
        password: &[u8],
    ) -> Result<ChangedMasterPassword, MobileError> {
        self.require_presence(now)?;
        self.presence.ensure_not_cooling(now)?;
        let choice = self.vault_key_choice();
        let vault = self.vault.as_mut().ok_or(MobileError::Locked)?;
        match crate::recovery::complete(vault, clock, password, choice) {
            Ok(changed) => {
                self.advance_epoch();
                Ok(changed)
            }
            Err(Refusal::Credential(error)) => {
                self.presence.record_failure(now)?;
                Err(error)
            }
            Err(Refusal::Other(error)) => Err(error),
        }
    }

    fn vault_key_choice(&self) -> sesame_core::storage::VaultKeyChoice {
        match self.sync.as_ref() {
            Some(inner) if crate::sync::holds_sync_files(inner) => {
                sesame_core::storage::VaultKeyChoice::Keep
            }
            _ => sesame_core::storage::VaultKeyChoice::Replace,
        }
    }

    pub(crate) fn setup_complete(&self) -> Result<bool, MobileError> {
        Ok(self.vault()?.setup_complete)
    }

    pub(crate) fn resume_recovery_setup(&mut self) -> Result<Vec<u8>, MobileError> {
        let vault = self.vault.as_mut().ok_or(MobileError::Locked)?;
        let kit = setup::resume(vault)?;
        self.advance_epoch();
        Ok(kit)
    }

    pub(crate) fn complete_recovery_setup(&mut self, kit: &[u8]) -> Result<(), MobileError> {
        let vault = self.vault.as_mut().ok_or(MobileError::Locked)?;
        setup::complete(vault, kit)?;
        self.advance_epoch();
        Ok(())
    }

    pub(crate) fn vault_name(&self) -> Result<String, MobileError> {
        Ok(self.vault()?.snapshot().vault_name)
    }

    pub(crate) fn logins(&self) -> Result<Vec<LoginSummary>, MobileError> {
        self.ranked_logins(|entry| Some(((), login_summary(entry, false))))
    }

    fn ranked_logins<R: Ord>(
        &self,
        rank: impl Fn(&VaultEntry) -> Option<(R, LoginSummary)>,
    ) -> Result<Vec<LoginSummary>, MobileError> {
        let vault = self.vault()?;
        let mut logins = Vec::new();
        for summary in vault.snapshot().entries {
            let item = vault
                .open_item(&summary.id)
                .map_err(|_| MobileError::Internal)?;
            if let TaggedItem::Login(entry) = &*item {
                logins.extend(rank(entry));
            }
        }
        logins.sort_by(|(left_rank, left), (right_rank, right)| {
            left_rank
                .cmp(right_rank)
                .then_with(|| left.title.to_lowercase().cmp(&right.title.to_lowercase()))
                .then_with(|| left.id.cmp(&right.id))
        });
        Ok(logins.into_iter().map(|(_, login)| login).collect())
    }

    pub(crate) fn logins_for(
        &self,
        target: &FillTarget,
        app_label: &str,
    ) -> Result<Vec<LoginSummary>, MobileError> {
        let target = CanonicalTarget::new(target).ok_or(MobileError::InvalidInput)?;
        let Some(origin) = &target.web_origin else {
            return self.logins_for_app(&AppNames::new(target.package_name(), app_label));
        };
        let mut matches = self.ranked_logins(|entry| {
            let kind = login_match(entry, origin)?;
            Some((
                (kind, Reverse(entry.last_used_at)),
                login_summary(entry, true),
            ))
        })?;
        matches.truncate(MAX_MATCHING_LOGINS);
        Ok(matches)
    }

    fn logins_for_app(&self, app: &AppNames) -> Result<Vec<LoginSummary>, MobileError> {
        self.ranked_logins(|entry| {
            if !login_fillable_for(entry, None) {
                return None;
            }
            let rank = match app.match_kind(entry) {
                Some(kind) => (0, Some(kind), Reverse(entry.last_used_at)),
                None => (1, None, Reverse(None)),
            };
            Some((rank, login_summary(entry, rank.0 == 0)))
        })
    }

    pub(crate) fn logins_kept_to_one_address(
        &self,
        target: &FillTarget,
    ) -> Result<Vec<LoginSummary>, MobileError> {
        let target = CanonicalTarget::new(target).ok_or(MobileError::InvalidInput)?;
        let Some(origin) = &target.web_origin else {
            return Ok(Vec::new());
        };
        let mut found = self.ranked_logins(|entry| {
            whole_site_would_match(entry, origin).then(|| ((), login_summary(entry, false)))
        })?;
        found.truncate(MAX_MATCHING_LOGINS);
        Ok(found)
    }

    pub(crate) fn index(&self) -> Result<&SearchIndex, MobileError> {
        self.index.as_ref().ok_or(MobileError::Locked)
    }

    pub(crate) fn items(&self, kind: Option<ItemKind>) -> Result<Vec<ItemSummary>, MobileError> {
        Ok(self.index()?.items(kind))
    }

    pub(crate) fn home(&self) -> Result<Home, MobileError> {
        Ok(self.index()?.home())
    }

    pub(crate) fn search(
        &self,
        query: &str,
        kind: Option<ItemKind>,
        limit: u32,
    ) -> Result<Vec<ItemSummary>, MobileError> {
        self.index()?.search(query, kind, limit)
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
        if !login_allowed_for(vault, item_id, target.web_origin.as_ref()) {
            return Err(MobileError::ReleaseRefused);
        }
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
            TaggedItem::Login(entry)
                if entry.revision == pending.revision
                    && login_fillable_for(entry, pending.target.web_origin.as_ref()) =>
            {
                Ok(ReleasedLogin {
                    username: username_to_fill(entry).as_bytes().to_vec(),
                    password: entry.password.as_bytes().to_vec(),
                })
            }
            _ => Err(MobileError::ReleaseRefused),
        }
    }

    pub(crate) fn cancel(&mut self, ticket: &str) {
        self.pending.remove(ticket);
    }

    pub(crate) fn folder_list(&self) -> Result<Vec<Folder>, MobileError> {
        Ok(self.vault()?.snapshot().folders)
    }

    pub(crate) fn item_detail(&self, id: &str) -> Result<ItemDetail, MobileError> {
        detail::item_detail(self.vault()?, id)
    }

    pub(crate) fn grant_presence(
        &mut self,
        now: Instant,
        master_password: &[u8],
    ) -> Result<(), MobileError> {
        let vault = self.vault.as_ref().ok_or(MobileError::Locked)?;
        self.presence.ensure_not_cooling(now)?;
        let verified =
            password_text(master_password).and_then(|secret| verify_master_password(vault, secret));
        if matches!(verified, Ok(true)) {
            return self.presence.grant(now, self.epoch);
        }
        self.presence.record_failure(now)?;
        Err(match verified {
            Ok(_) => MobileError::PasswordIncorrect,
            Err(error) => error,
        })
    }

    pub(crate) fn change_master_password(
        &mut self,
        now: Instant,
        current_password: Option<&[u8]>,
        recovery_kit: Option<&[u8]>,
        new_password: &[u8],
    ) -> Result<ChangedMasterPassword, MobileError> {
        let choice = self.vault_key_choice();
        let vault = self.vault.as_mut().ok_or(MobileError::Locked)?;
        self.presence.ensure_not_cooling(now)?;
        match rotation::change(vault, current_password, recovery_kit, new_password, choice) {
            Ok(changed) => {
                self.advance_epoch();
                Ok(changed)
            }
            Err(Refusal::Credential(error)) => {
                self.presence.record_failure(now)?;
                Err(error)
            }
            Err(Refusal::Other(error)) => Err(error),
        }
    }

    pub(crate) fn reveal_field(
        &mut self,
        now: Instant,
        id: &str,
        kind: ItemKind,
        key: &str,
    ) -> Result<Vec<u8>, MobileError> {
        let vault = self.vault.as_ref().ok_or(MobileError::Locked)?;
        self.presence.record_secret_read(now)?;
        detail::reveal(vault, id, kind, key)
    }

    pub(crate) fn codes(&self) -> Result<Vec<CodeSummary>, MobileError> {
        codes::codes(self.vault()?)
    }

    pub(crate) fn current_code(&self, id: &str) -> Result<CurrentCode, MobileError> {
        codes::current_code(self.vault()?, id)
    }

    pub(crate) fn health(&self) -> Result<HealthReport, MobileError> {
        health::health(self.vault()?)
    }

    pub(crate) fn advance_epoch(&mut self) {
        self.epoch = self.epoch.wrapping_add(1);
        self.pending.clear();
        self.presence.revoke();
        self.pending_restore = None;
        self.pending_import = None;
    }

    #[cfg(test)]
    pub(crate) fn epoch(&self) -> u64 {
        self.epoch
    }

    pub(crate) fn sync_epoch(&self) -> u64 {
        self.epoch
    }

    pub(crate) fn require_sync_epoch(&self, expected: u64) -> Result<(), MobileError> {
        if self.epoch != expected
            || self.vault.is_none()
            || self.pending_restore.is_some()
            || self.pending_import.is_some()
        {
            return Err(MobileError::SyncStale);
        }
        Ok(())
    }

    pub(crate) fn vault_mut_for_sync(&mut self) -> Result<&mut UnlockedVault, MobileError> {
        self.vault.as_mut().ok_or(MobileError::Locked)
    }

    pub(crate) fn sync_commit_payload(
        &mut self,
        expected_epoch: u64,
        next_payload: VaultPayload,
    ) -> Result<(), MobileError> {
        self.require_sync_epoch(expected_epoch)?;
        self.commit(next_payload)
    }

    pub(crate) fn finish_sync_adoption(&mut self, expected_epoch: u64) -> Result<(), MobileError> {
        self.require_sync_epoch(expected_epoch)?;
        let payload = self
            .vault()?
            .open_payload()
            .map_err(|_| MobileError::Internal)?;
        self.index = Some(SearchIndex::from_payload(&payload));
        self.advance_epoch();
        Ok(())
    }

    pub(crate) fn open_payload(&self) -> Result<OpenedPayload, MobileError> {
        self.vault()?
            .open_payload()
            .map_err(|_| MobileError::Internal)
    }

    pub(crate) fn commit(&mut self, next_payload: VaultPayload) -> Result<(), MobileError> {
        self.commit_with(next_payload, |vault, next_payload| {
            commit_payload_change(vault, next_payload).map_err(commit_error)
        })
    }

    pub(crate) fn commit_with<T>(
        &mut self,
        next_payload: VaultPayload,
        save: impl FnOnce(&mut UnlockedVault, VaultPayload) -> Result<T, MobileError>,
    ) -> Result<T, MobileError> {
        let next_index = SearchIndex::from_payload(&next_payload);
        let vault = self.vault.as_mut().ok_or(MobileError::Locked)?;
        let saved = save(vault, next_payload)?;
        self.advance_epoch();
        self.index = Some(next_index);
        Ok(saved)
    }

    pub(crate) fn lock(&mut self) {
        self.vault = None;
        self.index = None;
        self.advance_epoch();
    }
}

#[derive(uniffi::Object)]
pub struct VaultSession {
    core: Mutex<SessionCore>,
}

impl VaultSession {
    pub(crate) fn from_core(core: SessionCore) -> Arc<Self> {
        Arc::new(Self {
            core: Mutex::new(core),
        })
    }

    pub(crate) fn with_core<T>(
        &self,
        operation: impl FnOnce(&mut SessionCore) -> Result<T, MobileError>,
    ) -> Result<T, MobileError> {
        #[cfg(test)]
        run_before_lock();
        let mut core = self.core.lock().map_err(|_| MobileError::Internal)?;
        operation(&mut core)
    }
}

#[cfg(test)]
thread_local! {
    pub(crate) static BEFORE_LOCK: std::cell::RefCell<Option<Box<dyn FnMut()>>> =
        const { std::cell::RefCell::new(None) };
}

#[cfg(test)]
fn run_before_lock() {
    let taken = BEFORE_LOCK.with(|slot| slot.borrow_mut().take());
    if let Some(mut hook) = taken {
        hook();
        BEFORE_LOCK.with(|slot| {
            let mut slot = slot.borrow_mut();
            if slot.is_none() {
                *slot = Some(hook);
            }
        });
    }
}

#[uniffi::export]
impl VaultSession {
    #[uniffi::constructor]
    pub fn unlock(path: String, master_password: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        let master_password = Zeroizing::new(master_password);
        let core = SessionCore::open(&path, &master_password)?;
        Ok(Self::from_core(core))
    }

    #[uniffi::constructor]
    pub fn unlock_with_sync(
        path: String,
        master_password: Vec<u8>,
        sync: Arc<crate::sync::SyncService>,
    ) -> Result<Arc<Self>, MobileError> {
        let master_password = Zeroizing::new(master_password);
        let mut core = SessionCore::open_with_sync(
            Instant::now(),
            &path,
            &master_password,
            Some(sync.inner()),
        )?;
        core.sync = Some(sync.shared_inner());
        Ok(Self::from_core(core))
    }

    #[uniffi::constructor]
    pub fn unlock_recovery(path: String, recovery_kit: Vec<u8>) -> Result<Arc<Self>, MobileError> {
        let kit = Zeroizing::new(recovery_kit);
        Ok(Self::from_core(SessionCore::open_recovery(
            &path, &kit, None,
        )?))
    }

    #[uniffi::constructor]
    pub fn unlock_recovery_with_sync(
        path: String,
        recovery_kit: Vec<u8>,
        sync: Arc<crate::sync::SyncService>,
    ) -> Result<Arc<Self>, MobileError> {
        let kit = Zeroizing::new(recovery_kit);
        let mut core = SessionCore::open_recovery(&path, &kit, Some(sync.inner()))?;
        core.sync = Some(sync.shared_inner());
        Ok(Self::from_core(core))
    }

    #[uniffi::constructor]
    pub fn unlock_with_device_key(
        path: String,
        unlock_key: Vec<u8>,
        sync: Option<Arc<crate::sync::SyncService>>,
    ) -> Result<Arc<Self>, MobileError> {
        let unlock_key = Zeroizing::new(unlock_key);
        let mut core = SessionCore::open_with_device_key(
            &path,
            &unlock_key,
            sync.as_ref().map(|service| service.inner()),
        )?;
        core.sync = sync.map(|service| service.shared_inner());
        Ok(Self::from_core(core))
    }

    pub fn device_unlock_key(&self, master_password: Vec<u8>) -> Result<Vec<u8>, MobileError> {
        let master_password = Zeroizing::new(master_password);
        self.with_core(|core| core.device_unlock_key(Instant::now(), &master_password))
    }

    pub fn is_locked(&self) -> bool {
        self.core.lock().map_or(true, |core| core.is_locked())
    }

    pub fn vault_name(&self) -> Result<String, MobileError> {
        self.with_core(|core| core.vault_name())
    }

    pub fn setup_complete(&self) -> Result<bool, MobileError> {
        self.with_core(|core| core.setup_complete())
    }

    pub fn resume_recovery_setup(&self) -> Result<Vec<u8>, MobileError> {
        self.with_core(|core| core.resume_recovery_setup())
    }

    pub fn complete_recovery_setup(&self, kit: Vec<u8>) -> Result<(), MobileError> {
        let kit = Zeroizing::new(kit);
        self.with_core(|core| core.complete_recovery_setup(&kit))
    }

    pub fn logins(&self) -> Result<Vec<LoginSummary>, MobileError> {
        self.with_core(|core| core.logins())
    }

    pub fn logins_for(
        &self,
        target: FillTarget,
        app_label: String,
    ) -> Result<Vec<LoginSummary>, MobileError> {
        self.with_core(|core| core.logins_for(&target, &app_label))
    }

    pub fn logins_kept_to_one_address(
        &self,
        target: FillTarget,
    ) -> Result<Vec<LoginSummary>, MobileError> {
        self.with_core(|core| core.logins_kept_to_one_address(&target))
    }

    pub fn items(&self, kind: Option<ItemKind>) -> Result<Vec<ItemSummary>, MobileError> {
        self.with_core(|core| core.items(kind))
    }

    pub fn home(&self) -> Result<Home, MobileError> {
        self.with_core(|core| core.home())
    }

    pub fn search(
        &self,
        query: String,
        kind: Option<ItemKind>,
        limit: u32,
    ) -> Result<Vec<ItemSummary>, MobileError> {
        self.with_core(|core| core.search(&query, kind, limit))
    }

    pub fn item_detail(&self, id: String) -> Result<ItemDetail, MobileError> {
        self.with_core(|core| core.item_detail(&id))
    }

    pub fn grant_presence(&self, master_password: Vec<u8>) -> Result<(), MobileError> {
        let master_password = Zeroizing::new(master_password);
        self.with_core(|core| core.grant_presence(Instant::now(), &master_password))
    }

    pub fn reveal_field(
        &self,
        id: String,
        kind: ItemKind,
        key: String,
    ) -> Result<Vec<u8>, MobileError> {
        self.with_core(|core| core.reveal_field(Instant::now(), &id, kind, &key))
    }

    pub fn codes(&self) -> Result<Vec<CodeSummary>, MobileError> {
        self.with_core(|core| core.codes())
    }

    pub fn current_code(&self, id: String) -> Result<CurrentCode, MobileError> {
        self.with_core(|core| core.current_code(&id))
    }

    pub fn health(&self) -> Result<HealthReport, MobileError> {
        self.with_core(|core| core.health())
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
mod reveal_tests;
#[cfg(test)]
mod setup_tests;
#[cfg(test)]
mod tests;
