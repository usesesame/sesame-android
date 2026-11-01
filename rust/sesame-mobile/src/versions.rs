use std::collections::HashMap;

use sesame_core::history::{history_summaries, history_version_preview, restore_version};
use sesame_core::types::HistoryOperation;

use crate::error::{builder_error, MobileError};
use crate::search::ItemSummary;
use crate::session::{SessionCore, VaultSession};

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum VersionOperation {
    Edit,
    Restore,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HistoryEntry {
    pub version: String,
    pub captured_at: u64,
    pub operation: VersionOperation,
    pub changed: Vec<String>,
}

impl SessionCore {
    pub(crate) fn history(&self, id: &str) -> Result<Vec<HistoryEntry>, MobileError> {
        let id = id.trim();
        let payload = self.open_payload()?;
        let positions: HashMap<&str, usize> = payload
            .history
            .iter()
            .enumerate()
            .map(|(position, entry)| (entry.id.as_str(), position))
            .collect();
        let mut entries: Vec<(usize, HistoryEntry)> = history_summaries(&payload)
            .into_iter()
            .filter(|summary| summary.item_id == id)
            .map(|summary| {
                let position = positions.get(summary.id.as_str()).copied().unwrap_or(0);
                let entry = HistoryEntry {
                    version: summary.id,
                    captured_at: summary.captured_at,
                    operation: match summary.operation {
                        HistoryOperation::Edit => VersionOperation::Edit,
                        HistoryOperation::Restore => VersionOperation::Restore,
                    },
                    changed: summary.changed,
                };
                (position, entry)
            })
            .collect();
        entries.sort_by(|left, right| {
            right
                .1
                .captured_at
                .cmp(&left.1.captured_at)
                .then_with(|| right.0.cmp(&left.0))
        });
        Ok(entries.into_iter().map(|(_, entry)| entry).collect())
    }

    pub(crate) fn restore_version(
        &mut self,
        id: &str,
        version: &str,
    ) -> Result<ItemSummary, MobileError> {
        let id = id.trim();
        let version = version.trim();
        let payload = self.open_payload()?;
        history_version_preview(&payload, version).map_err(builder_error)?;
        let (next, restored_id) = restore_version(&payload, version).map_err(builder_error)?;
        drop(payload);
        if restored_id != id {
            return Err(MobileError::ItemNotFound);
        }
        self.commit(next)?;
        self.index()?.summary(id).ok_or(MobileError::Internal)
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn history(&self, id: String) -> Result<Vec<HistoryEntry>, MobileError> {
        self.with_core(|core| core.history(&id))
    }

    pub fn restore_version(&self, id: String, version: String) -> Result<ItemSummary, MobileError> {
        self.with_core(|core| core.restore_version(&id, &version))
    }
}

#[cfg(test)]
mod tests;
