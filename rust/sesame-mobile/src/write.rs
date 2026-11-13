use std::collections::HashSet;

use sesame_core::storage::{
    payload_with_added_item_tag, payload_with_item_favourite, payload_with_recorded_item_use,
};
use sesame_core::trash::{restore_item as restore_trashed, trash_item, trash_summaries};
use sesame_core::types::VaultPayload;
use sesame_core::util::unix_timestamp;

use crate::drafts::{Draft, ItemDraft};
use crate::error::{builder_error, MobileError, ValidationReason};
use crate::lineage;
use crate::logins;
use crate::records;
use crate::search::{kind_of, summarize, ItemKind, ItemSummary};
use crate::session::{SessionCore, VaultSession};

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TrashEntry {
    pub item: ItemSummary,
    pub deleted_at: u64,
}

fn check_target(payload: &VaultPayload, draft: &Draft) -> Result<(), MobileError> {
    let id = draft.chosen_id()?;
    let existing = id.as_deref().and_then(|id| payload.active_item(id));
    match (existing, draft.expected_revision) {
        (Some(item), Some(expected)) => {
            if kind_of(&item) != draft.kind {
                return Err(MobileError::invalid(ValidationReason::KindMismatch, "kind"));
            }
            if lineage::revision(&item) != expected {
                return Err(MobileError::RevisionConflict);
            }
            Ok(())
        }
        (Some(_), None) => Err(MobileError::IdTaken),
        (None, Some(_)) => Err(MobileError::ItemNotFound),
        (None, None) => Ok(()),
    }
}

impl SessionCore {
    pub(crate) fn save_item(&mut self, draft: Draft, now: u64) -> Result<ItemSummary, MobileError> {
        let payload = self.open_payload()?;
        check_target(&payload, &draft)?;
        let mut next = (*payload).clone();
        drop(payload);
        let id = match draft.kind {
            ItemKind::Login => logins::apply(&mut next, draft, now)?,
            _ => records::apply(&mut next, draft, now)?,
        };
        self.commit(next)?;
        self.index()?.summary(&id).ok_or(MobileError::Internal)
    }

    pub(crate) fn delete_item(
        &mut self,
        id: &str,
        expected_revision: u32,
    ) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let mut next = (*payload).clone();
        drop(payload);
        let item = next
            .take_active_item(id.trim())
            .ok_or(MobileError::ItemNotFound)?;
        if lineage::revision(&item) != expected_revision {
            return Err(MobileError::RevisionConflict);
        }
        trash_item(&mut next, item);
        self.commit(next)
    }

    pub(crate) fn trash(&self) -> Result<Vec<TrashEntry>, MobileError> {
        let payload = self.open_payload()?;
        let live = trash_summaries(&payload);
        let mut entries: Vec<TrashEntry> = payload
            .trash
            .iter()
            .filter(|trashed| {
                live.iter().any(|summary| {
                    summary.id == trashed.item.id() && summary.deleted_at == trashed.deleted_at
                })
            })
            .map(|trashed| TrashEntry {
                item: summarize(&trashed.item),
                deleted_at: trashed.deleted_at,
            })
            .collect();
        entries.sort_by(|left, right| {
            right
                .deleted_at
                .cmp(&left.deleted_at)
                .then_with(|| left.item.id.cmp(&right.item.id))
        });
        Ok(entries)
    }

    pub(crate) fn restore_item(&mut self, id: &str) -> Result<ItemSummary, MobileError> {
        let id = id.trim();
        let payload = self.open_payload()?;
        let next = restore_trashed(&payload, id).map_err(builder_error)?;
        drop(payload);
        self.commit(next)?;
        self.index()?.summary(id).ok_or(MobileError::Internal)
    }

    pub(crate) fn set_favourite(&mut self, id: &str, value: bool) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let next =
            payload_with_item_favourite(&payload, id.trim(), value).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }

    pub(crate) fn record_item_use(&mut self, id: &str) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let next = payload_with_recorded_item_use(&payload, id.trim()).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }

    pub(crate) fn add_tag(&mut self, id: &str, tag: &str) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let ids = HashSet::from([id.trim().to_string()]);
        let next = payload_with_added_item_tag(&payload, &ids, tag).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }

    pub(crate) fn remove_tag(&mut self, id: &str, tag: &str) -> Result<(), MobileError> {
        let tag = tag.trim();
        if tag.is_empty() {
            return Err(MobileError::invalid(ValidationReason::Required, "tag"));
        }
        let payload = self.open_payload()?;
        let mut next = (*payload).clone();
        drop(payload);
        let item = next
            .item_metadata_mut(id.trim())
            .ok_or(MobileError::ItemNotFound)?;
        let before = item.item_tags().len();
        item.item_tags_mut()
            .retain(|existing| !existing.eq_ignore_ascii_case(tag));
        if item.item_tags().len() == before {
            return Ok(());
        }
        item.mark_item_changed(unix_timestamp());
        self.commit(next)
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn save_item(&self, draft: ItemDraft) -> Result<ItemSummary, MobileError> {
        let draft = Draft::from(draft);
        self.with_core(|core| core.save_item(draft, unix_timestamp()))
    }

    pub fn delete_item(&self, id: String, expected_revision: u32) -> Result<(), MobileError> {
        self.with_core(|core| core.delete_item(&id, expected_revision))
    }

    pub fn trash(&self) -> Result<Vec<TrashEntry>, MobileError> {
        self.with_core(|core| core.trash())
    }

    pub fn restore_item(&self, id: String) -> Result<ItemSummary, MobileError> {
        self.with_core(|core| core.restore_item(&id))
    }

    pub fn set_favourite(&self, id: String, value: bool) -> Result<(), MobileError> {
        self.with_core(|core| core.set_favourite(&id, value))
    }

    pub fn record_item_use(&self, id: String) -> Result<(), MobileError> {
        self.with_core(|core| core.record_item_use(&id))
    }

    pub fn add_tag(&self, id: String, tag: String) -> Result<(), MobileError> {
        self.with_core(|core| core.add_tag(&id, &tag))
    }

    pub fn remove_tag(&self, id: String, tag: String) -> Result<(), MobileError> {
        self.with_core(|core| core.remove_tag(&id, &tag))
    }
}

#[cfg(test)]
mod tests;
