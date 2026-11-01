use std::collections::BTreeSet;

use sesame_core::history::capture_history;
use sesame_core::secret_fields::SecretSlots;
use sesame_core::types::{
    Card, CustomFieldEntry, CustomRecord, DocumentMetadata, Identity, SecureNote, SoftwareLicense,
    SshKey, TaggedItem, VaultPayload, WifiNetwork,
};
use sesame_core::util::random_id;

use crate::drafts::{clean_record_tags, clean_title, Draft, Fields, SecretInput, Secrets, Slot};
use crate::error::{builder_error, MobileError, ValidationReason};
use crate::lineage;
use crate::search::ItemKind;

type Rules = &'static [(&'static str, usize)];

struct KindRules {
    texts: Rules,
    secrets: Rules,
}

const IDENTITY_RULES: KindRules = KindRules {
    texts: &[
        ("fullName", 256),
        ("email", 320),
        ("phone", 64),
        ("addressLine1", 256),
        ("addressLine2", 256),
        ("city", 128),
        ("region", 128),
        ("postalCode", 32),
        ("country", 128),
    ],
    secrets: &[],
};

const CARD_RULES: KindRules = KindRules {
    texts: &[
        ("cardholderName", 256),
        ("expiryMonth", 8),
        ("expiryYear", 8),
        ("brand", 64),
        ("notes", 4_000),
    ],
    secrets: &[("number", 32), ("securityCode", 8)],
};

const WIFI_RULES: KindRules = KindRules {
    texts: &[("ssid", 64), ("securityType", 32), ("notes", 4_000)],
    secrets: &[("password", 256)],
};

const SSH_RULES: KindRules = KindRules {
    texts: &[("keyType", 32), ("publicKey", 4_000), ("notes", 4_000)],
    secrets: &[("privateKey", 16_000), ("passphrase", 256)],
};

const LICENSE_RULES: KindRules = KindRules {
    texts: &[
        ("productName", 256),
        ("purchasedFrom", 256),
        ("purchaseDate", 32),
        ("notes", 4_000),
    ],
    secrets: &[("licenseKey", 512)],
};

const DOCUMENT_RULES: KindRules = KindRules {
    texts: &[
        ("documentType", 64),
        ("issuingAuthority", 256),
        ("issueDate", 32),
        ("expiryDate", 32),
        ("notes", 4_000),
    ],
    secrets: &[("documentNumber", 128)],
};

const NOTE_BODY_MAX: usize = 20_000;
const CUSTOM_NOTES_MAX: usize = 4_000;
const CUSTOM_FIELD_LABEL_MAX: usize = 160;
const CUSTOM_FIELD_VALUE_MAX: usize = 4_000;
const CUSTOM_MAX_FIELDS: usize = 50;
const CUSTOM_FIELD_KINDS: [&str; 3] = ["text", "secret", "date"];

fn rules_for(kind: ItemKind) -> Option<KindRules> {
    match kind {
        ItemKind::Identity => Some(IDENTITY_RULES),
        ItemKind::Card => Some(CARD_RULES),
        ItemKind::WifiNetwork => Some(WIFI_RULES),
        ItemKind::SshKey => Some(SSH_RULES),
        ItemKind::SoftwareLicense => Some(LICENSE_RULES),
        ItemKind::Document => Some(DOCUMENT_RULES),
        ItemKind::Login | ItemKind::SecureNote | ItemKind::CustomRecord => None,
    }
}

fn keeps_legacy_fields(kind: ItemKind) -> bool {
    matches!(
        kind,
        ItemKind::Login | ItemKind::Identity | ItemKind::SecureNote | ItemKind::Card
    )
}

struct Parts {
    fields: Fields,
    slots: Vec<(&'static str, Slot)>,
}

impl Parts {
    fn text(&self, key: &str) -> String {
        self.fields.trimmed(key)
    }

    fn secret(&self, key: &str) -> String {
        self.slots
            .iter()
            .find(|(slot_key, _)| *slot_key == key)
            .map(|(_, slot)| slot.value.to_string())
            .unwrap_or_default()
    }
}

struct Parsed {
    item: TaggedItem,
    kept: Vec<String>,
}

struct Common {
    id: String,
    title: String,
    tags: Vec<String>,
    now: u64,
}

fn standard(
    kind: ItemKind,
    rules: &KindRules,
    common: Common,
    fields: Vec<crate::drafts::DraftField>,
    secrets: Vec<SecretInput>,
) -> Result<Parsed, MobileError> {
    let fields = Fields::collect(
        fields,
        |key| rules.texts.iter().any(|(allowed, _)| *allowed == key),
        &[],
    )?;
    fields.check_limits(rules.texts)?;
    let secrets = Secrets::collect(secrets, |key| {
        rules.secrets.iter().any(|(allowed, _)| *allowed == key)
    })?;
    let mut slots = Vec::with_capacity(rules.secrets.len());
    for (key, max) in rules.secrets {
        slots.push((*key, secrets.slot(key, *max)?));
    }
    let parts = Parts { fields, slots };
    Ok(Parsed {
        item: fresh(kind, common, &parts)?,
        kept: secrets.keys(),
    })
}

fn fresh(kind: ItemKind, common: Common, parts: &Parts) -> Result<TaggedItem, MobileError> {
    let Common {
        id,
        title,
        tags,
        now,
    } = common;
    Ok(match kind {
        ItemKind::Identity => {
            let mut item = Identity::default();
            item.id = id;
            item.label = title;
            item.full_name = parts.text("fullName");
            item.email = parts.text("email");
            item.phone = parts.text("phone");
            item.address_line1 = parts.text("addressLine1");
            item.address_line2 = parts.text("addressLine2");
            item.city = parts.text("city");
            item.region = parts.text("region");
            item.postal_code = parts.text("postalCode");
            item.country = parts.text("country");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::Identity(item)
        }
        ItemKind::Card => {
            let mut item = Card::default();
            item.id = id;
            item.title = title;
            item.cardholder_name = parts.text("cardholderName");
            item.number = parts.secret("number");
            item.expiry_month = parts.text("expiryMonth");
            item.expiry_year = parts.text("expiryYear");
            item.security_code = parts.secret("securityCode");
            item.brand = parts.text("brand");
            item.notes = parts.text("notes");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::Card(item)
        }
        ItemKind::WifiNetwork => {
            let mut item = WifiNetwork::default();
            item.id = id;
            item.title = title;
            item.ssid = parts.text("ssid");
            item.password = parts.secret("password");
            item.security_type = parts.text("securityType");
            item.notes = parts.text("notes");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::WifiNetwork(item)
        }
        ItemKind::SshKey => {
            let mut item = SshKey::default();
            item.id = id;
            item.title = title;
            item.key_type = parts.text("keyType");
            item.private_key = parts.secret("privateKey");
            item.public_key = parts.text("publicKey");
            item.passphrase = parts.secret("passphrase");
            item.notes = parts.text("notes");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::SshKey(item)
        }
        ItemKind::SoftwareLicense => {
            let mut item = SoftwareLicense::default();
            item.id = id;
            item.title = title;
            item.license_key = parts.secret("licenseKey");
            item.product_name = parts.text("productName");
            item.purchased_from = parts.text("purchasedFrom");
            item.purchase_date = parts.text("purchaseDate");
            item.notes = parts.text("notes");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::SoftwareLicense(item)
        }
        ItemKind::Document => {
            let mut item = DocumentMetadata::default();
            item.id = id;
            item.title = title;
            item.document_type = parts.text("documentType");
            item.document_number = parts.secret("documentNumber");
            item.issuing_authority = parts.text("issuingAuthority");
            item.issue_date = parts.text("issueDate");
            item.expiry_date = parts.text("expiryDate");
            item.notes = parts.text("notes");
            item.tags = tags;
            item.created_at = now;
            item.updated_at = now;
            item.revision = 1;
            TaggedItem::Document(item)
        }
        ItemKind::Login | ItemKind::SecureNote | ItemKind::CustomRecord => {
            return Err(MobileError::Internal)
        }
    })
}

fn secure_note(
    common: Common,
    fields: Vec<crate::drafts::DraftField>,
    secrets: Vec<SecretInput>,
    already_locked: bool,
) -> Result<Parsed, MobileError> {
    let fields = Fields::collect(fields, |key| matches!(key, "content" | "locked"), &[])?;
    let locked = fields.flag("locked")? || already_locked;
    if locked && fields.has("content") {
        return Err(MobileError::invalid(ValidationReason::Unknown, "content"));
    }
    let secrets = Secrets::collect(secrets, |key| locked && key == "content")?;
    let content = if locked {
        secrets.slot("content", NOTE_BODY_MAX)?.value.to_string()
    } else {
        fields.check_limits(&[("content", NOTE_BODY_MAX)])?;
        fields.trimmed("content")
    };
    let mut note = SecureNote::default();
    note.id = common.id;
    note.title = common.title;
    note.content = content;
    note.locked = locked;
    note.tags = common.tags;
    note.created_at = common.now;
    note.updated_at = common.now;
    note.revision = 1;
    Ok(Parsed {
        item: TaggedItem::SecureNote(note),
        kept: secrets.keys(),
    })
}

fn custom_field_key(key: &str) -> Option<(usize, &str)> {
    let rest = key.strip_prefix("field:")?;
    let (index, part) = rest.split_once(':')?;
    if !matches!(part, "label" | "kind" | "value")
        || !index.bytes().all(|byte| byte.is_ascii_digit())
    {
        return None;
    }
    Some((index.parse().ok()?, part))
}

fn custom_secret_key(key: &str) -> Option<usize> {
    let rest = key.strip_prefix("field:")?;
    let (target, source) = rest.split_once("<-").unwrap_or((rest, rest));
    let digits = |text: &str| !text.is_empty() && text.bytes().all(|byte| byte.is_ascii_digit());
    if !digits(target) || !digits(source) {
        return None;
    }
    source.parse::<usize>().ok()?;
    target.parse().ok()
}

fn custom_record(
    common: Common,
    fields: Vec<crate::drafts::DraftField>,
    secrets: Vec<SecretInput>,
) -> Result<Parsed, MobileError> {
    let fields = Fields::collect(
        fields,
        |key| key == "notes" || custom_field_key(key).is_some(),
        &[],
    )?;
    fields.check_limits(&[("notes", CUSTOM_NOTES_MAX)])?;
    let indexes: BTreeSet<usize> = fields
        .keys()
        .filter_map(|key| custom_field_key(key).map(|(index, _)| index))
        .collect();
    if indexes.len() > CUSTOM_MAX_FIELDS {
        return Err(MobileError::invalid(ValidationReason::TooMany, "fields"));
    }
    if indexes.iter().copied().ne(0..indexes.len()) {
        return Err(MobileError::invalid(ValidationReason::Invalid, "fields"));
    }
    let mut entries = Vec::with_capacity(indexes.len());
    for index in 0..indexes.len() {
        let label_key = format!("field:{index}:label");
        let value_key = format!("field:{index}:value");
        let label = fields.text(&label_key).trim();
        if label.is_empty() {
            return Err(MobileError::invalid(ValidationReason::Required, &label_key));
        }
        if label.chars().count() > CUSTOM_FIELD_LABEL_MAX {
            return Err(MobileError::invalid(ValidationReason::TooLong, &label_key));
        }
        let kind_key = format!("field:{index}:kind");
        let kind = if CUSTOM_FIELD_KINDS.contains(&fields.text(&kind_key)) {
            fields.text(&kind_key).to_string()
        } else {
            "text".to_string()
        };
        if kind == "secret" && fields.has(&value_key) {
            return Err(MobileError::invalid(ValidationReason::Unknown, &value_key));
        }
        if fields.text(&value_key).chars().count() > CUSTOM_FIELD_VALUE_MAX {
            return Err(MobileError::invalid(ValidationReason::TooLong, &value_key));
        }
        entries.push(CustomFieldEntry {
            label: label.to_string(),
            value: fields.trimmed(&value_key),
            kind,
        });
    }
    let secrets = Secrets::collect(secrets, |_| true)?;
    let mut targets = BTreeSet::new();
    for secret_key in secrets.keys() {
        let target = custom_secret_key(&secret_key)
            .filter(|target| {
                entries
                    .get(*target)
                    .is_some_and(|entry| entry.kind == "secret")
            })
            .ok_or_else(|| MobileError::invalid(ValidationReason::Unknown, "secrets"))?;
        if !targets.insert(target) {
            return Err(MobileError::invalid(ValidationReason::Duplicate, "secrets"));
        }
    }
    for secret_key in secrets.keys() {
        let Some(target) = custom_secret_key(&secret_key) else {
            continue;
        };
        let slot = secrets.slot(&secret_key, CUSTOM_FIELD_VALUE_MAX)?;
        if let Some(entry) = entries.get_mut(target) {
            entry.value = slot.value.to_string();
        }
    }
    let mut record = CustomRecord::default();
    record.id = common.id;
    record.title = common.title;
    record.fields = entries;
    record.notes = fields.trimmed("notes");
    record.tags = common.tags;
    record.created_at = common.now;
    record.updated_at = common.now;
    record.revision = 1;
    Ok(Parsed {
        item: TaggedItem::CustomRecord(record),
        kept: secrets.keys(),
    })
}

fn carry(item: &mut TaggedItem, previous: &TaggedItem, kept: &[String]) -> Result<(), MobileError> {
    lineage::set_lineage(
        item,
        lineage::created_at(previous),
        lineage::revision(previous).saturating_add(1),
    );
    let old = previous.metadata();
    let new = item.metadata_mut();
    new.set_item_folder_id(old.item_folder_id().map(str::to_string));
    new.set_item_favourite(old.item_favourite());
    new.set_item_last_used_at(old.item_last_used_at());
    match (item, previous) {
        (TaggedItem::Identity(new), TaggedItem::Identity(old)) => {
            new.legacy_fields = old.legacy_fields.clone();
            new.keep_secrets(old, kept);
        }
        (TaggedItem::SecureNote(new), TaggedItem::SecureNote(old)) => {
            new.legacy_fields = old.legacy_fields.clone();
            new.locked |= old.locked;
            new.keep_secrets(old, kept);
        }
        (TaggedItem::Card(new), TaggedItem::Card(old)) => {
            new.legacy_fields = old.legacy_fields.clone();
            new.keep_secrets(old, kept);
        }
        (TaggedItem::WifiNetwork(new), TaggedItem::WifiNetwork(old)) => {
            new.keep_secrets(old, kept);
        }
        (TaggedItem::SshKey(new), TaggedItem::SshKey(old)) => {
            new.keep_secrets(old, kept);
        }
        (TaggedItem::SoftwareLicense(new), TaggedItem::SoftwareLicense(old)) => {
            new.keep_secrets(old, kept);
        }
        (TaggedItem::Document(new), TaggedItem::Document(old)) => {
            new.attachments = old.attachments.clone();
            new.keep_secrets(old, kept);
        }
        (TaggedItem::CustomRecord(new), TaggedItem::CustomRecord(old)) => {
            new.keep_secrets(old, kept);
        }
        _ => return Err(MobileError::invalid(ValidationReason::KindMismatch, "kind")),
    }
    Ok(())
}

pub(crate) fn apply(
    next: &mut VaultPayload,
    draft: Draft,
    now: u64,
) -> Result<String, MobileError> {
    let chosen_id = draft.chosen_id()?;
    let Draft {
        kind,
        title,
        folder_id,
        tags,
        fields,
        secrets,
        totp,
        ..
    } = draft;
    if totp.is_some() {
        return Err(MobileError::invalid(ValidationReason::Unknown, "totp"));
    }
    let existing = chosen_id.as_deref().and_then(|id| next.active_item(id));
    let common = Common {
        id: chosen_id.clone().unwrap_or_else(random_id),
        title: clean_title(&title)?,
        tags: clean_record_tags(tags)?,
        now,
    };
    let secrets = if keeps_legacy_fields(kind) {
        Secrets::without_legacy(secrets)?
    } else {
        secrets
    };
    let parsed = match kind {
        ItemKind::SecureNote => {
            let already_locked =
                matches!(&existing, Some(TaggedItem::SecureNote(note)) if note.locked);
            secure_note(common, fields, secrets, already_locked)?
        }
        ItemKind::CustomRecord => custom_record(common, fields, secrets)?,
        ItemKind::Login => return Err(MobileError::Internal),
        other => match rules_for(other) {
            Some(rules) => standard(other, &rules, common, fields, secrets)?,
            None => return Err(MobileError::Internal),
        },
    };
    let Parsed { mut item, kept } = parsed;
    let id = item.id().to_string();
    match existing {
        Some(_) => {
            let previous = next
                .take_active_item(&id)
                .ok_or(MobileError::ItemNotFound)?;
            carry(&mut item, &previous, &kept)?;
            capture_history(next, previous);
        }
        None => assign_creation_folder(next, &mut item, folder_id.as_deref())?,
    }
    next.insert_active_item(&mut item).map_err(builder_error)?;
    Ok(id)
}

fn assign_creation_folder(
    payload: &VaultPayload,
    item: &mut TaggedItem,
    folder_id: Option<&str>,
) -> Result<(), MobileError> {
    let Some(folder_id) = folder_id.map(str::trim).filter(|id| !id.is_empty()) else {
        return Ok(());
    };
    if !payload.folders.iter().any(|folder| folder.id == folder_id) {
        return Err(MobileError::invalid(
            ValidationReason::FolderMissing,
            "folderId",
        ));
    }
    item.metadata_mut()
        .set_item_folder_id(Some(folder_id.to_string()));
    Ok(())
}
