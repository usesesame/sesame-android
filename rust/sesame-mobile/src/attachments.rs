use std::time::Instant;

use sesame_core::types::{Attachment, DocumentMetadata, TaggedItem, VaultPayload};
use sesame_core::util::{random_id, unix_timestamp};
use zeroize::Zeroizing;

use crate::detail::ItemDetail;
use crate::error::{MobileError, ValidationReason};
use crate::session::{SessionCore, VaultSession};

const MAX_ATTACHMENT_BYTES: usize = 5 * 1024 * 1024;
const MAX_ATTACHMENTS: usize = 5;

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct DocumentAttachment {
    pub id: String,
    pub filename: String,
    pub content_type: String,
    pub size_bytes: u64,
}

fn document_mut<'a>(
    payload: &'a mut VaultPayload,
    id: &str,
    expected_revision: u32,
) -> Result<&'a mut DocumentMetadata, MobileError> {
    if !payload.documents.iter().any(|document| document.id == id) {
        return Err(if payload.active_item(id).is_some() {
            MobileError::WrongKind
        } else {
            MobileError::ItemNotFound
        });
    }
    let document = payload
        .documents
        .iter_mut()
        .find(|document| document.id == id)
        .ok_or(MobileError::ItemNotFound)?;
    if document.revision != expected_revision {
        return Err(MobileError::RevisionConflict);
    }
    Ok(document)
}

fn validate(filename: &str, content_type: &str, data: &[u8]) -> Result<(), MobileError> {
    if filename.is_empty() {
        return Err(MobileError::invalid(ValidationReason::Required, "filename"));
    }
    if filename.chars().count() > 200 {
        return Err(MobileError::invalid(ValidationReason::TooLong, "filename"));
    }
    if filename
        .chars()
        .any(|ch| ch.is_control() || matches!(ch, '/' | '\\'))
    {
        return Err(MobileError::invalid(ValidationReason::Invalid, "filename"));
    }
    if content_type.chars().count() > 128 || content_type.chars().any(char::is_control) {
        return Err(MobileError::invalid(
            ValidationReason::Invalid,
            "contentType",
        ));
    }
    if data.is_empty() {
        return Err(MobileError::invalid(
            ValidationReason::Required,
            "attachment",
        ));
    }
    if data.len() > MAX_ATTACHMENT_BYTES {
        return Err(MobileError::invalid(
            ValidationReason::TooLong,
            "attachment",
        ));
    }
    Ok(())
}

fn mark_changed(document: &mut DocumentMetadata) -> Result<(), MobileError> {
    document.revision = document
        .revision
        .checked_add(1)
        .ok_or(MobileError::RevisionConflict)?;
    document.updated_at = unix_timestamp();
    Ok(())
}

impl SessionCore {
    pub(crate) fn document_attachments(
        &self,
        id: &str,
    ) -> Result<Vec<DocumentAttachment>, MobileError> {
        let item = self
            .vault_ref()?
            .open_item(id)
            .map_err(|_| MobileError::ItemNotFound)?;
        let TaggedItem::Document(document) = &*item else {
            return Err(MobileError::WrongKind);
        };
        Ok(document
            .attachments
            .iter()
            .map(|attachment| DocumentAttachment {
                id: attachment.id.clone(),
                filename: attachment.filename.clone(),
                content_type: attachment.content_type.clone(),
                size_bytes: attachment.data.len() as u64,
            })
            .collect())
    }

    pub(crate) fn add_document_attachment(
        &mut self,
        id: &str,
        expected_revision: u32,
        filename: &str,
        content_type: &str,
        data: &[u8],
    ) -> Result<ItemDetail, MobileError> {
        self.vault_ref()?;
        let filename = filename.trim();
        let content_type = content_type.trim();
        validate(filename, content_type, data)?;
        let payload = self.open_payload()?;
        let mut next = (*payload).clone();
        drop(payload);
        let document = document_mut(&mut next, id, expected_revision)?;
        if document.attachments.len() >= MAX_ATTACHMENTS {
            return Err(MobileError::invalid(
                ValidationReason::TooMany,
                "attachments",
            ));
        }
        mark_changed(document)?;
        document.attachments.push(Attachment {
            id: random_id(),
            filename: filename.to_string(),
            content_type: content_type.to_string(),
            size: data.len() as u64,
            data: data.to_vec(),
        });
        self.commit(next)?;
        self.item_detail(id)
    }

    pub(crate) fn remove_document_attachment(
        &mut self,
        id: &str,
        attachment_id: &str,
        expected_revision: u32,
    ) -> Result<ItemDetail, MobileError> {
        let payload = self.open_payload()?;
        let mut next = (*payload).clone();
        drop(payload);
        let document = document_mut(&mut next, id, expected_revision)?;
        if !document
            .attachments
            .iter()
            .any(|attachment| attachment.id == attachment_id)
        {
            return Err(MobileError::ItemNotFound);
        }
        mark_changed(document)?;
        document
            .attachments
            .retain(|attachment| attachment.id != attachment_id);
        self.commit(next)?;
        self.item_detail(id)
    }

    pub(crate) fn read_document_attachment(
        &self,
        now: Instant,
        id: &str,
        attachment_id: &str,
        expected_revision: u32,
    ) -> Result<Vec<u8>, MobileError> {
        self.require_presence(now)?;
        let item = self
            .vault_ref()?
            .open_item(id)
            .map_err(|_| MobileError::ItemNotFound)?;
        let TaggedItem::Document(document) = &*item else {
            return Err(MobileError::WrongKind);
        };
        if document.revision != expected_revision {
            return Err(MobileError::RevisionConflict);
        }
        let attachment = document
            .attachments
            .iter()
            .find(|attachment| attachment.id == attachment_id)
            .ok_or(MobileError::ItemNotFound)?;
        if attachment.data.len() > MAX_ATTACHMENT_BYTES {
            return Err(MobileError::invalid(
                ValidationReason::TooLong,
                "attachment",
            ));
        }
        Ok(attachment.data.clone())
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn document_attachments(&self, id: String) -> Result<Vec<DocumentAttachment>, MobileError> {
        self.with_core(|core| core.document_attachments(&id))
    }

    pub fn add_document_attachment(
        &self,
        id: String,
        expected_revision: u32,
        filename: String,
        content_type: String,
        content: Vec<u8>,
    ) -> Result<ItemDetail, MobileError> {
        let content = Zeroizing::new(content);
        self.with_core(|core| {
            core.add_document_attachment(&id, expected_revision, &filename, &content_type, &content)
        })
    }

    pub fn remove_document_attachment(
        &self,
        id: String,
        attachment_id: String,
        expected_revision: u32,
    ) -> Result<ItemDetail, MobileError> {
        self.with_core(|core| {
            core.remove_document_attachment(&id, &attachment_id, expected_revision)
        })
    }

    pub fn read_document_attachment(
        &self,
        id: String,
        attachment_id: String,
        expected_revision: u32,
    ) -> Result<Vec<u8>, MobileError> {
        self.with_core(|core| {
            core.read_document_attachment(Instant::now(), &id, &attachment_id, expected_revision)
        })
    }
}

#[cfg(test)]
mod tests;
