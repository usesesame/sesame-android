use std::collections::HashSet;

use sesame_core::storage::{
    create_folder_in_payload, delete_folder_from_payload, payload_with_item_folder_id,
    rename_folder_in_payload,
};

use crate::error::{builder_error, MobileError, ValidationReason};
use crate::session::{SessionCore, VaultSession};

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Folder {
    pub id: String,
    pub name: String,
}

impl SessionCore {
    pub(crate) fn folders(&self) -> Result<Vec<Folder>, MobileError> {
        let listed = self.folder_list()?;
        let mut folders: Vec<Folder> = listed
            .iter()
            .map(|folder| Folder {
                id: folder.id.clone(),
                name: folder.name.clone(),
            })
            .collect();
        folders.sort_by_cached_key(|folder| (folder.name.to_lowercase(), folder.id.clone()));
        Ok(folders)
    }

    pub(crate) fn create_folder(&mut self, name: &str) -> Result<Folder, MobileError> {
        if name.trim().is_empty() {
            return Err(MobileError::invalid(ValidationReason::Required, "name"));
        }
        let payload = self.open_payload()?;
        let next = create_folder_in_payload(&payload, name).map_err(builder_error)?;
        let created = next
            .folders
            .iter()
            .find(|folder| !payload.folders.iter().any(|known| known.id == folder.id))
            .map(|folder| Folder {
                id: folder.id.clone(),
                name: folder.name.clone(),
            })
            .ok_or(MobileError::Internal)?;
        drop(payload);
        self.commit(next)?;
        Ok(created)
    }

    pub(crate) fn rename_folder(&mut self, id: &str, name: &str) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let next = rename_folder_in_payload(&payload, id.trim(), name).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }

    pub(crate) fn delete_folder(&mut self, id: &str) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let next = delete_folder_from_payload(&payload, id.trim()).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }

    pub(crate) fn set_item_folder(
        &mut self,
        id: &str,
        folder_id: Option<&str>,
    ) -> Result<(), MobileError> {
        let payload = self.open_payload()?;
        let ids = HashSet::from([id.trim().to_string()]);
        let next = payload_with_item_folder_id(&payload, &ids, folder_id).map_err(builder_error)?;
        drop(payload);
        self.commit(next)
    }
}

#[uniffi::export]
impl VaultSession {
    pub fn folders(&self) -> Result<Vec<Folder>, MobileError> {
        self.with_core(|core| core.folders())
    }

    pub fn create_folder(&self, name: String) -> Result<Folder, MobileError> {
        self.with_core(|core| core.create_folder(&name))
    }

    pub fn rename_folder(&self, id: String, name: String) -> Result<(), MobileError> {
        self.with_core(|core| core.rename_folder(&id, &name))
    }

    pub fn delete_folder(&self, id: String) -> Result<(), MobileError> {
        self.with_core(|core| core.delete_folder(&id))
    }

    pub fn set_item_folder(
        &self,
        id: String,
        folder_id: Option<String>,
    ) -> Result<(), MobileError> {
        self.with_core(|core| core.set_item_folder(&id, folder_id.as_deref()))
    }
}

#[cfg(test)]
mod tests;
