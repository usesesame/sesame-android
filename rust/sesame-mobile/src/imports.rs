use std::collections::HashSet;

use sesame_core::backup::snapshot_vault_revision;
use sesame_core::imports::{parse_import_entries, validate_import_entries, ParsedImport};
use sesame_core::pending_import::{take_matching, PendingImport};
use sesame_core::snapshot::{
    duplicate_key, entries_by_duplicate_key, existing_import_relation, is_duplicate_key_eligible,
    should_skip_exact_duplicate,
};
use sesame_core::storage::materialize_entry_folder;
use sesame_core::types::{
    Card, ExistingImportRelation, FidelityCounts as CoreFidelityCounts, Identity,
    ImportAccounting as CoreAccounting, ImportFidelity as CoreFidelity, ImportItemReason,
    SecureNote, SshKey, TaggedItem, VaultEntry, VaultPayload,
};
use zeroize::{Zeroize, Zeroizing};

use crate::error::{builder_error, MobileError};
use crate::session::{SessionCore, VaultSession};

pub(crate) const MAX_IMPORT_BYTES: usize = 25 * 1024 * 1024;

struct FormatSpec {
    id: &'static str,
    name: &'static str,
    authenticator: bool,
    extension: &'static str,
}

const fn spec(
    id: &'static str,
    name: &'static str,
    authenticator: bool,
    extension: &'static str,
) -> FormatSpec {
    FormatSpec {
        id,
        name,
        authenticator,
        extension,
    }
}

const FORMATS: [FormatSpec; 18] = [
    spec(
        "bitwarden-json",
        "Bitwarden JSON (recommended)",
        false,
        "json",
    ),
    spec("bitwarden-csv", "Bitwarden CSV", false, "csv"),
    spec("dashlane-csv", "Dashlane CSV", false, "csv"),
    spec("lastpass-csv", "LastPass CSV", false, "csv"),
    spec("onepassword-csv", "1Password CSV", false, "csv"),
    spec("keepass-csv", "KeePass CSV", false, "csv"),
    spec("chrome-csv", "Google Chrome CSV", false, "csv"),
    spec("edge-csv", "Microsoft Edge CSV", false, "csv"),
    spec("brave-csv", "Brave CSV", false, "csv"),
    spec("google-csv", "Google Password Manager CSV", false, "csv"),
    spec("apple-csv", "Apple Passwords CSV", false, "csv"),
    spec("firefox-csv", "Firefox CSV", false, "csv"),
    spec("proton-pass-csv", "Proton Pass CSV", false, "csv"),
    spec("keeper-csv", "Keeper CSV", false, "csv"),
    spec("nordpass-csv", "NordPass CSV", false, "csv"),
    spec(
        "otpauth-txt",
        "Authenticator app (otpauth links)",
        true,
        "txt",
    ),
    spec("aegis-json", "Aegis JSON", true, "json"),
    spec("2fas-json", "2FAS JSON", true, "json"),
];

fn format_spec(id: &str) -> Option<&'static FormatSpec> {
    FORMATS.iter().find(|format| format.id == id)
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportFormat {
    pub id: String,
    pub name: String,
    pub authenticator: bool,
    pub extension: String,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ImportReason {
    CounterBasedCode,
    SteamCode,
    UnsupportedCodeType,
    TransferLink,
    UnsupportedItemType,
    UnsupportedAlgorithm,
    UnknownAlgorithm,
    UnusableCode,
    MissingCredentials,
    UnreadableRow,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportReasonCount {
    pub reason: ImportReason,
    pub count: u32,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportAccounting {
    pub supplied: u32,
    pub accepted: u32,
    pub retained: u32,
    pub unsupported: u32,
    pub malformed: u32,
    pub reasons: Vec<ImportReasonCount>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct FidelityCounts {
    pub imported: u32,
    pub transformed: u32,
    pub legacy: u32,
    pub malformed: u32,
    pub intentionally_omitted: u32,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportFidelity {
    pub logins: FidelityCounts,
    pub secure_notes: FidelityCounts,
    pub cards: FidelityCounts,
    pub identities: FidelityCounts,
    pub ssh_keys: FidelityCounts,
    pub passkeys: FidelityCounts,
    pub unsupported_items: FidelityCounts,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportPreview {
    pub token: String,
    pub total_entries: u32,
    pub exact_duplicates: u32,
    pub account_conflicts: u32,
    pub duplicate_entries: u32,
    pub missing_urls: u32,
    pub invalid_urls: u32,
    pub no_totp: u32,
    pub invalid_totp: u32,
    pub preserved_legacy_fields: u32,
    pub secure_notes: u32,
    pub cards: u32,
    pub identities: u32,
    pub ssh_keys: u32,
    pub passkeys_not_imported: u32,
    pub intentionally_omitted_items: u32,
    pub accounting: ImportAccounting,
    pub fidelity: ImportFidelity,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ImportResult {
    pub imported_entries: u32,
    pub imported_secure_notes: u32,
    pub imported_cards: u32,
    pub imported_identities: u32,
    pub imported_ssh_keys: u32,
    pub skipped_exact_duplicates: u32,
    pub safety_copy: String,
}

fn count(value: usize) -> u32 {
    u32::try_from(value).unwrap_or(u32::MAX)
}

fn reason(core: ImportItemReason) -> ImportReason {
    match core {
        ImportItemReason::CounterBasedCode => ImportReason::CounterBasedCode,
        ImportItemReason::SteamCode => ImportReason::SteamCode,
        ImportItemReason::UnsupportedCodeType => ImportReason::UnsupportedCodeType,
        ImportItemReason::TransferLink => ImportReason::TransferLink,
        ImportItemReason::UnsupportedItemType => ImportReason::UnsupportedItemType,
        ImportItemReason::UnsupportedAlgorithm => ImportReason::UnsupportedAlgorithm,
        ImportItemReason::UnknownAlgorithm => ImportReason::UnknownAlgorithm,
        ImportItemReason::UnusableCode => ImportReason::UnusableCode,
        ImportItemReason::MissingCredentials => ImportReason::MissingCredentials,
        ImportItemReason::UnreadableRow => ImportReason::UnreadableRow,
    }
}

fn accounting(core: &CoreAccounting) -> ImportAccounting {
    ImportAccounting {
        supplied: count(core.supplied),
        accepted: count(core.accepted),
        retained: count(core.retained),
        unsupported: count(core.unsupported),
        malformed: count(core.malformed),
        reasons: core
            .reasons
            .iter()
            .map(|known| ImportReasonCount {
                reason: reason(known.reason),
                count: count(known.count),
            })
            .collect(),
    }
}

fn fidelity_counts(core: &CoreFidelityCounts) -> FidelityCounts {
    FidelityCounts {
        imported: count(core.imported),
        transformed: count(core.transformed),
        legacy: count(core.legacy),
        malformed: count(core.malformed),
        intentionally_omitted: count(core.intentionally_omitted),
    }
}

fn fidelity(core: &CoreFidelity) -> ImportFidelity {
    ImportFidelity {
        logins: fidelity_counts(&core.logins),
        secure_notes: fidelity_counts(&core.secure_notes),
        cards: fidelity_counts(&core.cards),
        identities: fidelity_counts(&core.identities),
        ssh_keys: fidelity_counts(&core.ssh_keys),
        passkeys: fidelity_counts(&core.passkeys),
        unsupported_items: fidelity_counts(&core.unsupported_items),
    }
}

fn preserved_legacy_fields(parsed: &ParsedImport) -> usize {
    parsed
        .entries
        .iter()
        .map(|entry| entry.custom_fields.len() + entry.legacy_fields.len())
        .sum::<usize>()
        + parsed
            .secure_notes
            .iter()
            .map(|note| note.legacy_fields.len())
            .sum::<usize>()
        + parsed
            .cards
            .iter()
            .map(|card| card.legacy_fields.len())
            .sum::<usize>()
        + parsed
            .identities
            .iter()
            .map(|identity| identity.legacy_fields.len())
            .sum::<usize>()
}

struct DuplicateCounts {
    exact: usize,
    conflicts: usize,
    within_file: usize,
}

fn duplicate_counts(parsed: &ParsedImport, payload: &VaultPayload) -> DuplicateCounts {
    let existing = entries_by_duplicate_key(&payload.entries);
    let mut seen = HashSet::new();
    let mut counts = DuplicateCounts {
        exact: 0,
        conflicts: 0,
        within_file: 0,
    };
    for entry in &parsed.entries {
        if !is_duplicate_key_eligible(entry) {
            continue;
        }
        match existing_import_relation(entry, &existing) {
            ExistingImportRelation::ExactDuplicate => counts.exact += 1,
            ExistingImportRelation::AccountConflict => counts.conflicts += 1,
            ExistingImportRelation::None => {}
        }
        if !seen.insert(duplicate_key(entry)) {
            counts.within_file += 1;
        }
    }
    counts
}

fn describe(parsed: &mut ParsedImport, payload: &VaultPayload) -> ImportPreview {
    let missing_urls = parsed
        .entries
        .iter()
        .filter(|entry| entry.url.is_empty())
        .count();
    let no_totp = parsed
        .entries
        .iter()
        .filter(|entry| entry.totp.as_deref().unwrap_or_default().is_empty())
        .count();
    let issues = validate_import_entries(&mut parsed.entries);
    parsed.fidelity.logins.malformed += issues.invalid_urls + issues.invalid_totp;
    let duplicates = duplicate_counts(parsed, payload);
    ImportPreview {
        token: String::new(),
        total_entries: count(parsed.entries.len()),
        exact_duplicates: count(duplicates.exact),
        account_conflicts: count(duplicates.conflicts),
        duplicate_entries: count(duplicates.within_file),
        missing_urls: count(missing_urls),
        invalid_urls: count(issues.invalid_urls),
        no_totp: count(no_totp),
        invalid_totp: count(issues.invalid_totp),
        preserved_legacy_fields: count(preserved_legacy_fields(parsed)),
        secure_notes: count(parsed.secure_notes.len()),
        cards: count(parsed.cards.len()),
        identities: count(parsed.identities.len()),
        ssh_keys: count(parsed.ssh_keys.len()),
        passkeys_not_imported: count(parsed.passkeys_not_imported),
        intentionally_omitted_items: count(parsed.intentionally_omitted_items),
        accounting: accounting(&parsed.accounting),
        fidelity: fidelity(&parsed.fidelity),
    }
}

struct Staged {
    entries: Vec<VaultEntry>,
    secure_notes: Vec<SecureNote>,
    cards: Vec<Card>,
    identities: Vec<Identity>,
    ssh_keys: Vec<SshKey>,
}

impl Staged {
    fn take(pending: PendingImport) -> Self {
        let (entries, secure_notes, cards, identities, ssh_keys) = pending.into_parts();
        Self {
            entries,
            secure_notes,
            cards,
            identities,
            ssh_keys,
        }
    }

    fn insert_into(&mut self, payload: &mut VaultPayload) -> Result<(), MobileError> {
        for entry in &mut self.entries {
            materialize_entry_folder(payload, entry).map_err(builder_error)?;
        }
        for entry in self.entries.drain(..) {
            payload
                .insert_active_item(&mut TaggedItem::Login(entry))
                .map_err(builder_error)?;
        }
        for note in self.secure_notes.drain(..) {
            payload
                .insert_active_item(&mut TaggedItem::SecureNote(note))
                .map_err(builder_error)?;
        }
        for card in self.cards.drain(..) {
            payload
                .insert_active_item(&mut TaggedItem::Card(card))
                .map_err(builder_error)?;
        }
        for identity in self.identities.drain(..) {
            payload
                .insert_active_item(&mut TaggedItem::Identity(identity))
                .map_err(builder_error)?;
        }
        for key in self.ssh_keys.drain(..) {
            payload
                .insert_active_item(&mut TaggedItem::SshKey(key))
                .map_err(builder_error)?;
        }
        Ok(())
    }
}

impl Drop for Staged {
    fn drop(&mut self) {
        self.entries.zeroize();
        self.secure_notes.zeroize();
        self.cards.zeroize();
        self.identities.zeroize();
        self.ssh_keys.zeroize();
    }
}

impl SessionCore {
    pub(crate) fn preview_import(
        &mut self,
        format: &str,
        content: &[u8],
    ) -> Result<ImportPreview, MobileError> {
        let payload = self.open_payload()?;
        self.pending_import = None;
        let format = format_spec(format).ok_or(MobileError::ImportUnknownFormat)?;
        if content.len() > MAX_IMPORT_BYTES {
            return Err(MobileError::ImportTooLarge);
        }
        let text = std::str::from_utf8(content).map_err(|_| MobileError::ImportParseFailed)?;
        let mut parsed =
            parse_import_entries(text, format.id).map_err(|_| MobileError::ImportParseFailed)?;
        let mut preview = describe(&mut parsed, &payload);
        drop(payload);
        let pending = PendingImport::new(parsed);
        preview.token = pending.id.clone();
        self.pending_import = Some(pending);
        Ok(preview)
    }

    pub(crate) fn commit_import(
        &mut self,
        token: &str,
        skip_exact_duplicates: bool,
    ) -> Result<ImportResult, MobileError> {
        let payload = self.open_payload()?;
        let pending = take_matching(&mut self.pending_import, token.trim())
            .map_err(|_| MobileError::ImportStale)?;
        let mut staged = Staged::take(pending);
        let safety_copy = snapshot_vault_revision(&self.vault_ref()?.path, "import")
            .map_err(|_| MobileError::StorageFailed)?
            .unwrap_or_default();
        let mut skipped = 0;
        if skip_exact_duplicates {
            let existing = entries_by_duplicate_key(&payload.entries);
            staged.entries.retain(|entry| {
                let skip = should_skip_exact_duplicate(entry, &existing);
                if skip {
                    skipped += 1;
                }
                !skip
            });
        }
        let result = ImportResult {
            imported_entries: count(staged.entries.len()),
            imported_secure_notes: count(staged.secure_notes.len()),
            imported_cards: count(staged.cards.len()),
            imported_identities: count(staged.identities.len()),
            imported_ssh_keys: count(staged.ssh_keys.len()),
            skipped_exact_duplicates: count(skipped),
            safety_copy,
        };
        let mut next = (*payload).clone();
        drop(payload);
        staged.insert_into(&mut next)?;
        self.commit(next)?;
        Ok(result)
    }

    pub(crate) fn cancel_import(&mut self) {
        self.pending_import = None;
    }
}

#[uniffi::export]
pub fn import_formats() -> Vec<ImportFormat> {
    FORMATS
        .iter()
        .map(|format| ImportFormat {
            id: format.id.to_string(),
            name: format.name.to_string(),
            authenticator: format.authenticator,
            extension: format.extension.to_string(),
        })
        .collect()
}

#[uniffi::export]
impl VaultSession {
    pub fn preview_import(
        &self,
        format: String,
        content: Vec<u8>,
    ) -> Result<ImportPreview, MobileError> {
        let content = Zeroizing::new(content);
        self.with_core(|core| core.preview_import(&format, &content))
    }

    pub fn commit_import(
        &self,
        token: String,
        skip_exact_duplicates: bool,
    ) -> Result<ImportResult, MobileError> {
        self.with_core(|core| core.commit_import(&token, skip_exact_duplicates))
    }

    pub fn cancel_import(&self) {
        let _ = self.with_core(|core| {
            core.cancel_import();
            Ok(())
        });
    }
}

#[cfg(test)]
mod tests;
