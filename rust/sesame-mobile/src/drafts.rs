use zeroize::Zeroizing;

use crate::error::{MobileError, ValidationReason};
use crate::search::ItemKind;

pub(crate) const MAX_ID_CHARS: usize = 128;
pub(crate) const MAX_TITLE_CHARS: usize = 160;
pub(crate) const MAX_RECORD_TAG_CHARS: usize = 64;
pub(crate) const MAX_DRAFT_ENTRIES: usize = 1_000;

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct DraftField {
    pub key: String,
    pub value: String,
}

#[derive(uniffi::Record)]
pub struct DraftSecret {
    pub key: String,
    pub value: Option<Vec<u8>>,
}

#[derive(uniffi::Record)]
pub struct ItemDraft {
    pub id: Option<String>,
    pub kind: ItemKind,
    pub expected_revision: Option<u32>,
    pub title: String,
    pub folder_id: Option<String>,
    pub tags: Vec<String>,
    pub fields: Vec<DraftField>,
    pub secrets: Vec<DraftSecret>,
    pub totp: Option<Vec<u8>>,
}

pub(crate) struct SecretInput {
    pub key: String,
    pub value: Option<Zeroizing<Vec<u8>>>,
}

pub(crate) struct Draft {
    pub id: Option<String>,
    pub kind: ItemKind,
    pub expected_revision: Option<u32>,
    pub title: String,
    pub folder_id: Option<String>,
    pub tags: Vec<String>,
    pub fields: Vec<DraftField>,
    pub secrets: Vec<SecretInput>,
    pub totp: Option<Zeroizing<Vec<u8>>>,
}

impl From<ItemDraft> for Draft {
    fn from(draft: ItemDraft) -> Self {
        let ItemDraft {
            id,
            kind,
            expected_revision,
            title,
            folder_id,
            tags,
            fields,
            secrets,
            totp,
        } = draft;
        Self {
            id,
            kind,
            expected_revision,
            title,
            folder_id,
            tags,
            fields,
            secrets: secrets
                .into_iter()
                .map(|secret| SecretInput {
                    key: secret.key,
                    value: secret.value.map(Zeroizing::new),
                })
                .collect(),
            totp: totp.map(Zeroizing::new),
        }
    }
}

impl Draft {
    pub(crate) fn chosen_id(&self) -> Result<Option<String>, MobileError> {
        let Some(id) = self
            .id
            .as_deref()
            .map(str::trim)
            .filter(|id| !id.is_empty())
        else {
            return Ok(None);
        };
        if id.chars().count() > MAX_ID_CHARS {
            return Err(MobileError::invalid(ValidationReason::TooLong, "id"));
        }
        Ok(Some(id.to_string()))
    }
}

pub(crate) struct Fields(Vec<DraftField>);

impl Fields {
    pub(crate) fn collect(
        fields: Vec<DraftField>,
        accepts: impl Fn(&str) -> bool,
        repeatable: &[&str],
    ) -> Result<Self, MobileError> {
        if fields.len() > MAX_DRAFT_ENTRIES {
            return Err(MobileError::invalid(ValidationReason::TooMany, "fields"));
        }
        for (position, field) in fields.iter().enumerate() {
            if !accepts(&field.key) {
                return Err(MobileError::invalid(ValidationReason::Unknown, "fields"));
            }
            let repeats = repeatable.contains(&field.key.as_str());
            if !repeats
                && fields[..position]
                    .iter()
                    .any(|earlier| earlier.key == field.key)
            {
                return Err(MobileError::invalid(ValidationReason::Duplicate, "fields"));
            }
        }
        Ok(Self(fields))
    }

    pub(crate) fn text<'a>(&'a self, key: &'a str) -> &'a str {
        self.all(key).next().unwrap_or("")
    }

    pub(crate) fn trimmed(&self, key: &str) -> String {
        self.text(key).trim().to_string()
    }

    pub(crate) fn all<'a>(&'a self, key: &'a str) -> impl Iterator<Item = &'a str> {
        self.0
            .iter()
            .filter(move |field| field.key == key)
            .map(|field| field.value.as_str())
    }

    pub(crate) fn keys(&self) -> impl Iterator<Item = &str> {
        self.0.iter().map(|field| field.key.as_str())
    }

    pub(crate) fn has(&self, key: &str) -> bool {
        self.0.iter().any(|field| field.key == key)
    }

    pub(crate) fn flag(&self, key: &'static str) -> Result<bool, MobileError> {
        match self.all(key).next() {
            None => Ok(false),
            Some("true") => Ok(true),
            Some("false") => Ok(false),
            Some(_) => Err(MobileError::invalid(ValidationReason::Invalid, key)),
        }
    }

    pub(crate) fn check_limits(&self, rules: &[(&'static str, usize)]) -> Result<(), MobileError> {
        for (key, max) in rules {
            if self.text(key).chars().count() > *max {
                return Err(MobileError::invalid(ValidationReason::TooLong, key));
            }
        }
        Ok(())
    }
}

pub(crate) struct Slot {
    pub value: Zeroizing<String>,
    pub kept: bool,
}

pub(crate) struct Secrets(Vec<SecretInput>);

impl Secrets {
    pub(crate) fn collect(
        secrets: Vec<SecretInput>,
        accepts: impl Fn(&str) -> bool,
    ) -> Result<Self, MobileError> {
        if secrets.len() > MAX_DRAFT_ENTRIES {
            return Err(MobileError::invalid(ValidationReason::TooMany, "secrets"));
        }
        for (position, secret) in secrets.iter().enumerate() {
            if !accepts(&secret.key) {
                return Err(MobileError::invalid(ValidationReason::Unknown, "secrets"));
            }
            if secrets[..position]
                .iter()
                .any(|earlier| earlier.key == secret.key)
            {
                return Err(MobileError::invalid(ValidationReason::Duplicate, "secrets"));
            }
        }
        Ok(Self(secrets))
    }

    pub(crate) fn without_legacy(
        secrets: Vec<SecretInput>,
    ) -> Result<Vec<SecretInput>, MobileError> {
        let mut slots = Vec::with_capacity(secrets.len());
        for secret in secrets {
            if secret.key.starts_with("legacy:") {
                let untouched = secret.value.as_ref().is_none_or(|value| value.is_empty());
                if !untouched || secret.key["legacy:".len()..].parse::<u32>().is_err() {
                    return Err(MobileError::invalid(ValidationReason::Unknown, "secrets"));
                }
            } else {
                slots.push(secret);
            }
        }
        Ok(slots)
    }

    pub(crate) fn keys(&self) -> Vec<String> {
        self.0.iter().map(|secret| secret.key.clone()).collect()
    }

    pub(crate) fn slot(&self, key: &str, max: usize) -> Result<Slot, MobileError> {
        self.read(key, max, true)
    }

    pub(crate) fn raw_slot(&self, key: &str, max: usize) -> Result<Slot, MobileError> {
        self.read(key, max, false)
    }

    fn read(&self, key: &str, max: usize, trim: bool) -> Result<Slot, MobileError> {
        let Some(secret) = self.0.iter().find(|secret| secret.key == key) else {
            return Ok(Slot {
                value: Zeroizing::new(String::new()),
                kept: false,
            });
        };
        let Some(bytes) = secret.value.as_ref().filter(|bytes| !bytes.is_empty()) else {
            return Ok(Slot {
                value: Zeroizing::new(String::new()),
                kept: true,
            });
        };
        let text = std::str::from_utf8(bytes)
            .map_err(|_| MobileError::invalid(ValidationReason::Invalid, key))?;
        if text.chars().count() > max {
            return Err(MobileError::invalid(ValidationReason::TooLong, key));
        }
        let text = if trim { text.trim() } else { text };
        Ok(Slot {
            value: Zeroizing::new(text.to_string()),
            kept: true,
        })
    }
}

pub(crate) fn clean_title(title: &str) -> Result<String, MobileError> {
    let title = title.trim();
    if title.is_empty() {
        return Err(MobileError::invalid(ValidationReason::Required, "title"));
    }
    if title.chars().count() > MAX_TITLE_CHARS {
        return Err(MobileError::invalid(ValidationReason::TooLong, "title"));
    }
    Ok(title.to_string())
}

pub(crate) fn clean_record_tags(tags: Vec<String>) -> Result<Vec<String>, MobileError> {
    if tags
        .iter()
        .any(|tag| tag.chars().count() > MAX_RECORD_TAG_CHARS)
    {
        return Err(MobileError::invalid(ValidationReason::TooLong, "tags"));
    }
    Ok(tags
        .into_iter()
        .map(|tag| tag.trim().to_string())
        .filter(|tag| !tag.is_empty())
        .collect())
}
