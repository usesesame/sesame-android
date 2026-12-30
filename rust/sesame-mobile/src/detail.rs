use sesame_core::types::{CustomFieldEntry, Folder, LegacyField, TaggedItem};
use sesame_core::util::domain_from_url;
use sesame_core::UnlockedVault;
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::logins::{match_rule_key, MATCH_RULE};
use crate::search::{kind_of, ItemKind};

const SECRET_FIELD_KIND: &str = "secret";
const BACKUP_CODES: &str = "backupCodes";

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ItemField {
    pub key: String,
    pub label: String,
    pub value: String,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct SecretSlot {
    pub key: String,
    pub label: String,
    pub filled: bool,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct LoginPasskey {
    pub username: String,
    pub other_site: Option<String>,
    pub created_at: u64,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ItemDetail {
    pub id: String,
    pub kind: ItemKind,
    pub revision: u32,
    pub title: String,
    pub favourite: bool,
    pub folder_id: Option<String>,
    pub folder_name: Option<String>,
    pub tags: Vec<String>,
    pub created_at: u64,
    pub updated_at: u64,
    pub fields: Vec<ItemField>,
    pub secrets: Vec<SecretSlot>,
    pub has_totp: bool,
    pub passkeys: Vec<LoginPasskey>,
}

struct Slot {
    key: String,
    label: String,
    value: Zeroizing<String>,
}

impl Slot {
    fn filled(&self) -> bool {
        !self.value.trim().is_empty()
    }
}

#[derive(Default)]
struct Collected {
    fields: Vec<ItemField>,
    slots: Vec<Slot>,
}

impl Collected {
    fn field(&mut self, key: &str, value: &str) {
        self.labelled_field(key, "", value);
    }

    fn labelled_field(&mut self, key: &str, label: &str, value: &str) {
        if value.trim().is_empty() {
            return;
        }
        self.fields.push(ItemField {
            key: key.to_string(),
            label: label.to_string(),
            value: value.to_string(),
        });
    }

    fn flag(&mut self, key: &str, value: bool) {
        if value {
            self.field(key, "true");
        }
    }

    fn count(&mut self, key: &str, count: usize) {
        if count > 0 {
            self.field(key, &count.to_string());
        }
    }

    fn slot(&mut self, key: &str, label: &str, value: &str) {
        self.slots.push(Slot {
            key: key.to_string(),
            label: label.to_string(),
            value: Zeroizing::new(value.to_string()),
        });
    }

    fn custom(&mut self, fields: &[CustomFieldEntry]) {
        for (index, entry) in fields.iter().enumerate() {
            let key = format!("field:{index}");
            if entry.kind == SECRET_FIELD_KIND {
                self.slot(&key, &entry.label, &entry.value);
            } else {
                self.labelled_field(&key, &entry.label, &entry.value);
            }
        }
    }

    fn legacy(&mut self, legacy_fields: &[LegacyField]) {
        for (index, legacy) in legacy_fields.iter().enumerate() {
            let key = format!("legacy:{index}");
            if legacy.secret {
                self.slot(&key, &legacy.label, &legacy.value);
            } else {
                self.labelled_field(&key, &legacy.label, &legacy.value);
            }
        }
    }
}

fn collect(item: &TaggedItem) -> Collected {
    let mut found = Collected::default();
    match item {
        TaggedItem::Login(entry) => {
            found.field("username", &entry.username);
            found.field("email", &entry.email);
            found.field("url", &entry.url);
            found.field("urls", &entry.urls.join("\n"));
            if !entry.match_rule.is_exact() {
                found.field(MATCH_RULE, match_rule_key(entry.match_rule));
            }
            found.field(
                "recoveryEmail",
                entry.recovery_email.as_deref().unwrap_or(""),
            );
            found.field(
                "recoveryPhone",
                entry.recovery_phone.as_deref().unwrap_or(""),
            );
            found.flag("recoveryNotApplicable", entry.recovery_not_applicable);
            found.count("backupCodeCount", entry.backup_codes.len());
            found.field("notes", entry.notes.as_deref().unwrap_or(""));
            found.slot("password", "", &entry.password);
            found.slot(BACKUP_CODES, "", &entry.backup_codes.join("\n"));
            found.legacy(&entry.legacy_fields);
            found.custom(&entry.custom_fields);
        }
        TaggedItem::Identity(identity) => {
            found.field("fullName", &identity.full_name);
            found.field("email", &identity.email);
            found.field("phone", &identity.phone);
            found.field("addressLine1", &identity.address_line1);
            found.field("addressLine2", &identity.address_line2);
            found.field("city", &identity.city);
            found.field("region", &identity.region);
            found.field("postalCode", &identity.postal_code);
            found.field("country", &identity.country);
            found.legacy(&identity.legacy_fields);
        }
        TaggedItem::SecureNote(note) => {
            if note.locked {
                found.slot("content", "", &note.content);
            } else {
                found.field("content", &note.content);
            }
            found.legacy(&note.legacy_fields);
        }
        TaggedItem::Card(card) => {
            found.field("cardholderName", &card.cardholder_name);
            found.field("expiryMonth", &card.expiry_month);
            found.field("expiryYear", &card.expiry_year);
            found.field("brand", &card.brand);
            found.field("notes", &card.notes);
            found.slot("number", "", &card.number);
            found.slot("securityCode", "", &card.security_code);
            found.legacy(&card.legacy_fields);
        }
        TaggedItem::WifiNetwork(network) => {
            found.field("ssid", &network.ssid);
            found.field("securityType", &network.security_type);
            found.field("notes", &network.notes);
            found.slot("password", "", &network.password);
        }
        TaggedItem::SshKey(key) => {
            found.field("keyType", &key.key_type);
            found.field("publicKey", &key.public_key);
            found.field("notes", &key.notes);
            found.slot("privateKey", "", &key.private_key);
            found.slot("passphrase", "", &key.passphrase);
        }
        TaggedItem::SoftwareLicense(license) => {
            found.field("productName", &license.product_name);
            found.field("purchasedFrom", &license.purchased_from);
            found.field("purchaseDate", &license.purchase_date);
            found.field("notes", &license.notes);
            found.slot("licenseKey", "", &license.license_key);
        }
        TaggedItem::Document(document) => {
            found.field("documentType", &document.document_type);
            found.field("issuingAuthority", &document.issuing_authority);
            found.field("issueDate", &document.issue_date);
            found.field("expiryDate", &document.expiry_date);
            found.count("attachmentCount", document.attachments.len());
            found.field("notes", &document.notes);
            found.slot("documentNumber", "", &document.document_number);
        }
        TaggedItem::CustomRecord(record) => {
            found.custom(&record.fields);
            found.field("notes", &record.notes);
        }
    }
    found
}

fn revision_of(item: &TaggedItem) -> u32 {
    match item {
        TaggedItem::Login(entry) => entry.revision,
        TaggedItem::Identity(identity) => identity.revision,
        TaggedItem::SecureNote(note) => note.revision,
        TaggedItem::Card(card) => card.revision,
        TaggedItem::WifiNetwork(network) => network.revision,
        TaggedItem::SshKey(key) => key.revision,
        TaggedItem::SoftwareLicense(license) => license.revision,
        TaggedItem::Document(document) => document.revision,
        TaggedItem::CustomRecord(record) => record.revision,
    }
}

fn created_at_of(item: &TaggedItem) -> u64 {
    match item {
        TaggedItem::Login(entry) => entry.created_at,
        TaggedItem::Identity(identity) => identity.created_at,
        TaggedItem::SecureNote(note) => note.created_at,
        TaggedItem::Card(card) => card.created_at,
        TaggedItem::WifiNetwork(network) => network.created_at,
        TaggedItem::SshKey(key) => key.created_at,
        TaggedItem::SoftwareLicense(license) => license.created_at,
        TaggedItem::Document(document) => document.created_at,
        TaggedItem::CustomRecord(record) => record.created_at,
    }
}

fn has_totp(item: &TaggedItem) -> bool {
    match item {
        TaggedItem::Login(entry) => entry
            .totp
            .as_deref()
            .is_some_and(|seed| !seed.trim().is_empty()),
        _ => false,
    }
}

fn passkeys_of(item: &TaggedItem) -> Vec<LoginPasskey> {
    let TaggedItem::Login(entry) = item else {
        return Vec::new();
    };
    let site = domain_from_url(&entry.url);
    entry
        .passkeys
        .iter()
        .map(|passkey| LoginPasskey {
            username: if passkey.username.is_empty() {
                entry.username.clone()
            } else {
                passkey.username.clone()
            },
            other_site: (passkey.rp_id != site).then(|| passkey.rp_id.clone()),
            created_at: passkey.created_at,
        })
        .collect()
}

fn folder_name(item: &TaggedItem, folders: &[Folder]) -> Option<String> {
    let named = item
        .metadata()
        .item_folder_id()
        .and_then(|id| folders.iter().find(|folder| folder.id == id))
        .map(|folder| folder.name.clone())
        .filter(|name| !name.is_empty());
    match (named, item) {
        (Some(name), _) => Some(name),
        (None, TaggedItem::Login(entry)) if !entry.folder.is_empty() => Some(entry.folder.clone()),
        _ => None,
    }
}

pub(crate) fn detail_of(item: &TaggedItem, folders: &[Folder]) -> ItemDetail {
    let metadata = item.metadata();
    let collected = collect(item);
    ItemDetail {
        id: item.id().to_string(),
        kind: kind_of(item),
        revision: revision_of(item),
        title: metadata.item_title().to_string(),
        favourite: metadata.item_favourite(),
        folder_id: metadata.item_folder_id().map(str::to_string),
        folder_name: folder_name(item, folders),
        tags: metadata.item_tags().to_vec(),
        created_at: created_at_of(item),
        updated_at: metadata.item_updated_at(),
        fields: collected.fields,
        secrets: collected
            .slots
            .iter()
            .map(|slot| SecretSlot {
                key: slot.key.clone(),
                label: slot.label.clone(),
                filled: slot.filled(),
            })
            .collect(),
        has_totp: has_totp(item),
        passkeys: passkeys_of(item),
    }
}

pub(crate) fn item_detail(vault: &UnlockedVault, id: &str) -> Result<ItemDetail, MobileError> {
    let item = vault.open_item(id).map_err(|_| MobileError::ItemNotFound)?;
    Ok(detail_of(&item, &vault.snapshot().folders))
}

pub(crate) fn reveal(
    vault: &UnlockedVault,
    id: &str,
    kind: ItemKind,
    key: &str,
) -> Result<Vec<u8>, MobileError> {
    let item = vault.open_item(id).map_err(|_| MobileError::ItemNotFound)?;
    if kind_of(&item) != kind {
        return Err(MobileError::WrongKind);
    }
    let slot = collect(&item)
        .slots
        .into_iter()
        .find(|slot| slot.key == key)
        .ok_or(MobileError::UnknownSlot)?;
    if !slot.filled() {
        return Err(MobileError::EmptySlot);
    }
    Ok(slot.value.as_bytes().to_vec())
}

#[cfg(test)]
mod tests;
