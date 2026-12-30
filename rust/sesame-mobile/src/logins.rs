use sesame_core::imports::{entry_from_input, resolved_totp};
use sesame_core::storage::{materialize_entry_folder, payload_with_saved_login};
use sesame_core::types::{LoginInput, MatchRule, TaggedItem, VaultPayload};

use crate::drafts::{Draft, Fields, Secrets};
use crate::error::{builder_error, known_core_error, MobileError, ValidationReason};

pub(crate) const MATCH_RULE: &str = "matchRule";

const LOGIN_FIELDS: [&str; 9] = [
    "url",
    "urls",
    "username",
    "email",
    "notes",
    "recoveryEmail",
    "recoveryPhone",
    "recoveryNotApplicable",
    MATCH_RULE,
];

fn login_error(message: String) -> MobileError {
    known_core_error(&message)
        .unwrap_or_else(|| MobileError::invalid(ValidationReason::Invalid, "login"))
}

pub(crate) fn match_rule_key(rule: MatchRule) -> &'static str {
    match rule {
        MatchRule::Exact => "exact",
        MatchRule::Site => "site",
        MatchRule::Never => "never",
    }
}

fn chosen_match_rule(value: &str) -> Result<Option<MatchRule>, MobileError> {
    if value.is_empty() {
        return Ok(None);
    }
    [MatchRule::Exact, MatchRule::Site, MatchRule::Never]
        .into_iter()
        .find(|rule| match_rule_key(*rule) == value)
        .map(Some)
        .ok_or_else(|| MobileError::invalid(ValidationReason::Invalid, MATCH_RULE))
}

pub(crate) fn apply(
    next: &mut VaultPayload,
    draft: Draft,
    now: u64,
) -> Result<String, MobileError> {
    let chosen_id = draft.chosen_id()?;
    let Draft {
        title,
        folder_id,
        tags,
        fields,
        secrets,
        totp,
        ..
    } = draft;
    let fields = Fields::collect(fields, |key| LOGIN_FIELDS.contains(&key), &["urls"])?;
    let secrets = Secrets::collect(Secrets::without_legacy(secrets)?, |key| {
        matches!(key, "password" | "backupCodes")
    })?;
    let password = secrets.raw_slot("password", usize::MAX)?;
    let backup = secrets.raw_slot("backupCodes", usize::MAX)?;
    let totp_input = match totp {
        None => None,
        Some(bytes) => Some(
            std::str::from_utf8(&bytes)
                .map_err(|_| MobileError::invalid(ValidationReason::Invalid, "totp"))?
                .to_string(),
        ),
    };
    let match_rule = chosen_match_rule(fields.text(MATCH_RULE))?;
    let keep_backup_codes = backup.kept && backup.value.is_empty();
    let input = LoginInput {
        id: chosen_id,
        title,
        url: fields.text("url").to_string(),
        urls: fields.all("urls").map(str::to_string).collect(),
        tags,
        username: fields.text("username").to_string(),
        email: fields.text("email").to_string(),
        password: password.value.to_string(),
        folder: String::new(),
        folder_id,
        totp: totp_input.clone(),
        backup_codes: backup.value.lines().map(str::to_string).collect(),
        keep_backup_codes,
        recovery_email: fields.text("recoveryEmail").to_string(),
        recovery_phone: fields.text("recoveryPhone").to_string(),
        recovery_not_applicable: fields.flag("recoveryNotApplicable")?,
        notes: fields.text("notes").to_string(),
        match_rule,
        custom_fields: None,
        kept_secrets: None,
    };
    let mut entry = entry_from_input(input).map_err(login_error)?;
    entry.created_at = now;
    entry.updated_at = now;
    entry.password_updated_at = now;
    let entry_id = entry.id.clone();
    materialize_entry_folder(next, &mut entry).map_err(builder_error)?;
    let previous = next
        .entries
        .iter()
        .find(|saved| saved.id == entry_id)
        .cloned();
    match previous {
        Some(previous) => {
            let mut updated = entry;
            if previous.created_at > 0 {
                updated.created_at = previous.created_at;
            }
            updated.import_source = previous.import_source.clone();
            updated.legacy_fields = previous.legacy_fields.clone();
            updated.passkeys = previous.passkeys.clone();
            updated.custom_fields = previous.custom_fields.clone();
            updated.match_rule = match_rule.unwrap_or(previous.match_rule);
            updated.favourite = previous.favourite;
            updated.last_used_at = previous.last_used_at;
            updated.totp = resolved_totp(totp_input, previous.totp.clone());
            if keep_backup_codes && updated.backup_codes.is_empty() {
                updated.backup_codes = previous.backup_codes.clone();
            }
            let password = (!updated.password.is_empty()).then(|| updated.password.clone());
            *next =
                payload_with_saved_login(next, updated, password, now).map_err(builder_error)?;
        }
        None => next
            .insert_active_item(&mut TaggedItem::Login(entry))
            .map_err(builder_error)?,
    }
    Ok(entry_id)
}
