use std::collections::HashSet;

use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use base64::Engine;
use sesame_core::backup::save_import;
use sesame_core::imports::{
    parse_import_entries, parse_keepass_database, validate_import_entries, ImportedDocument,
    KeepassLimits, ParsedImport, KEEPASS_DATABASE,
};
use sesame_core::pending_import::{take_matching, PendingImport};
use sesame_core::snapshot::{
    duplicate_key, entries_by_duplicate_key, entry_contents_match, folder_name, folder_name_for,
    is_duplicate_key_eligible, should_skip_exact_duplicate,
};
use sesame_core::storage::{ensure_folder_named, materialize_entry_folder};
use sesame_core::types::{
    Card, DocumentMetadata, FidelityCounts as CoreFidelityCounts, Identity,
    ImportAccounting as CoreAccounting, ImportFidelity as CoreFidelity, ImportItemReason, Passkey,
    SecureNote, SshKey, TaggedItem, VaultEntry, VaultPayload,
};
use zeroize::{Zeroize, Zeroizing};

use crate::error::{builder_error, commit_error, keepass_error, MobileError};
use crate::password::password_text;
use crate::session::{SessionCore, VaultSession};

pub(crate) const MAX_IMPORT_BYTES: usize = 25 * 1024 * 1024;

pub(crate) const PHONE_LIMITS: KeepassLimits = KeepassLimits {
    argon2_memory_kib: 256 * 1024,
    argon2_total_kib: 16 * 1024 * 1024,
    aes_kdf_rounds: 250_000_000,
    opened_bytes: 64 * 1024 * 1024,
};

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

const P256_KEY: [u8; 19] = [
    0x06, 0x07, 0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01, 0x06, 0x08, 0x2a, 0x86, 0x48, 0xce, 0x3d,
    0x03, 0x01, 0x07,
];
const PRIVATE_NUMBER: [u8; 5] = [0x02, 0x01, 0x01, 0x04, 0x20];
const PUBLIC_POINT: [u8; 6] = [0xa1, 0x44, 0x03, 0x42, 0x00, 0x04];
const PUBLIC_POINT_BYTES: usize = 64;

const FORMATS: [FormatSpec; 19] = [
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
    spec(KEEPASS_DATABASE, "KeePassXC", false, "kdbx"),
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
    pub already_saved: u32,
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
    pub documents: u32,
    pub documents_already_saved: u32,
    pub parts_not_imported: u32,
    pub references_not_followed: u32,
    pub codes_kept_hidden: u32,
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
    pub imported_documents: u32,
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
    already_saved: usize,
    within_file: usize,
}

fn duplicate_counts(parsed: &ParsedImport, payload: &VaultPayload) -> DuplicateCounts {
    let existing = entries_by_duplicate_key(&payload.entries);
    let saved_without_account: HashSet<_> = payload
        .entries
        .iter()
        .filter(|saved| !is_duplicate_key_eligible(saved))
        .map(|saved| saved.title.as_str())
        .collect();
    let mut seen = HashSet::new();
    let mut counts = DuplicateCounts {
        already_saved: 0,
        within_file: 0,
    };
    for entry in &parsed.entries {
        if is_duplicate_key_eligible(entry) {
            let key = duplicate_key(entry);
            counts.already_saved += usize::from(existing.contains_key(&key));
            counts.within_file += usize::from(!seen.insert(key));
        } else if parsed.from_keepass && saved_without_account.contains(entry.title.as_str()) {
            counts.already_saved += 1;
        }
    }
    counts
}

fn documents_already_saved(parsed: &ParsedImport, payload: &VaultPayload) -> usize {
    let saved: HashSet<_> = payload
        .documents
        .iter()
        .map(|saved| saved.title.as_str())
        .collect();
    parsed
        .documents
        .iter()
        .filter(|imported| saved.contains(imported.document.title.as_str()))
        .count()
}

fn holds_exact_copy(payload: &VaultPayload, imported: &VaultEntry) -> bool {
    payload.entries.iter().any(|saved| {
        entry_contents_match(saved, imported)
            && folder_name_for(payload, saved).eq_ignore_ascii_case(&imported.folder)
            && imported.tags.iter().all(|tag| saved.tags.contains(tag))
    })
}

fn holds_same_document(payload: &VaultPayload, imported: &ImportedDocument) -> bool {
    payload.documents.iter().any(|saved| {
        holds_same_files(saved, &imported.document)
            && folder_name(payload, saved.folder_id.as_deref())
                .eq_ignore_ascii_case(&imported.folder)
    })
}

fn holds_same_files(saved: &DocumentMetadata, imported: &DocumentMetadata) -> bool {
    saved.title == imported.title
        && saved.attachments.len() == imported.attachments.len()
        && saved
            .attachments
            .iter()
            .zip(&imported.attachments)
            .all(|(saved, imported)| {
                saved.filename == imported.filename && saved.data == imported.data
            })
}

fn can_sign_on_the_desktop(passkey: &Passkey) -> bool {
    URL_SAFE_NO_PAD
        .decode(&passkey.private_key)
        .map(Zeroizing::new)
        .is_ok_and(|key| is_whole_p256_key(&key))
}

fn is_whole_p256_key(key: &[u8]) -> bool {
    let [0x30, 0x81, length, body @ ..] = key else {
        return false;
    };
    let holds = |part: &[u8]| body.windows(part.len()).any(|window| window == part);
    let point = body
        .len()
        .checked_sub(PUBLIC_POINT.len() + PUBLIC_POINT_BYTES)
        .and_then(|start| body.get(start..));
    usize::from(*length) == body.len()
        && holds(&P256_KEY)
        && holds(&PRIVATE_NUMBER)
        && point.is_some_and(|point| point.starts_with(&PUBLIC_POINT))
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
        .count()
        .saturating_sub(parsed.codes_kept_hidden);
    for entry in &mut parsed.entries {
        let read = entry.passkeys.len();
        entry.passkeys.retain(can_sign_on_the_desktop);
        parsed.passkeys_not_imported += read - entry.passkeys.len();
    }
    let issues = validate_import_entries(&mut parsed.entries);
    parsed.fidelity.logins.malformed += issues.invalid_urls + issues.invalid_totp;
    let duplicates = duplicate_counts(parsed, payload);
    ImportPreview {
        token: String::new(),
        total_entries: count(parsed.entries.len()),
        already_saved: count(duplicates.already_saved),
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
        documents: count(parsed.documents.len()),
        documents_already_saved: count(documents_already_saved(parsed, payload)),
        parts_not_imported: count(parsed.parts_not_imported),
        references_not_followed: count(parsed.references_not_followed),
        codes_kept_hidden: count(parsed.codes_kept_hidden),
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
    documents: Vec<ImportedDocument>,
}

impl Staged {
    fn take(pending: PendingImport) -> Self {
        let (entries, secure_notes, cards, identities, ssh_keys, documents) = pending.into_parts();
        Self {
            entries,
            secure_notes,
            cards,
            identities,
            ssh_keys,
            documents,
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
        for ImportedDocument {
            folder,
            mut document,
        } in self.documents.drain(..)
        {
            document.folder_id = ensure_folder_named(payload, &folder).map_err(builder_error)?;
            payload
                .insert_active_item(&mut TaggedItem::Document(document))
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
        for imported in &mut self.documents {
            imported.document.zeroize();
        }
    }
}

impl SessionCore {
    pub(crate) fn preview_import(
        &mut self,
        format: &str,
        content: &[u8],
    ) -> Result<ImportPreview, MobileError> {
        self.start_import()?;
        let format = format_spec(format).ok_or(MobileError::ImportUnknownFormat)?;
        if content.len() > MAX_IMPORT_BYTES {
            return Err(MobileError::ImportTooLarge);
        }
        let text = std::str::from_utf8(content).map_err(|_| MobileError::ImportParseFailed)?;
        let parsed =
            parse_import_entries(text, format.id).map_err(|_| MobileError::ImportParseFailed)?;
        self.hold_import(parsed)
    }

    fn start_import(&mut self) -> Result<(), MobileError> {
        self.vault_ref()?;
        self.pending_import = None;
        Ok(())
    }

    fn hold_import(&mut self, mut parsed: ParsedImport) -> Result<ImportPreview, MobileError> {
        let preview = self
            .open_payload()
            .map(|payload| describe(&mut parsed, &payload));
        let pending = PendingImport::new(parsed);
        let mut preview = preview?;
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
        let from_keepass = pending.from_keepass;
        let mut staged = Staged::take(pending);
        let mut skipped = 0;
        if skip_exact_duplicates {
            let found = staged.entries.len() + staged.documents.len();
            if from_keepass {
                staged
                    .entries
                    .retain(|entry| !holds_exact_copy(&payload, entry));
            } else {
                let existing = entries_by_duplicate_key(&payload.entries);
                staged
                    .entries
                    .retain(|entry| !should_skip_exact_duplicate(entry, &existing));
            }
            staged
                .documents
                .retain(|imported| !holds_same_document(&payload, imported));
            skipped = found - staged.entries.len() - staged.documents.len();
        }
        let mut result = ImportResult {
            imported_entries: count(staged.entries.len()),
            imported_secure_notes: count(staged.secure_notes.len()),
            imported_cards: count(staged.cards.len()),
            imported_identities: count(staged.identities.len()),
            imported_ssh_keys: count(staged.ssh_keys.len()),
            imported_documents: count(staged.documents.len()),
            skipped_exact_duplicates: count(skipped),
            safety_copy: String::new(),
        };
        let mut next = (*payload).clone();
        drop(payload);
        staged.insert_into(&mut next)?;
        result.safety_copy = self
            .commit_with(next, |vault, next| {
                save_import(vault, next).map_err(commit_error)
            })?
            .unwrap_or_default();
        Ok(result)
    }

    pub(crate) fn cancel_import(&mut self) {
        self.pending_import = None;
    }
}

fn read_keepass_database(database: &[u8], password: &[u8]) -> Result<ParsedImport, MobileError> {
    if database.len() > MAX_IMPORT_BYTES {
        return Err(MobileError::ImportTooLarge);
    }
    parse_keepass_database(database, password_text(password)?, &PHONE_LIMITS).map_err(keepass_error)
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

    pub fn preview_keepass_import(
        &self,
        database: Vec<u8>,
        password: Vec<u8>,
    ) -> Result<ImportPreview, MobileError> {
        let password = Zeroizing::new(password);
        self.with_core(SessionCore::start_import)?;
        let parsed = read_keepass_database(&database, &password)?;
        self.with_core(|core| core.hold_import(parsed))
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
