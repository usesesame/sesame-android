use sesame_core::snapshot::{current_totp, totp_from_value};
use sesame_core::types::TaggedItem;
use sesame_core::UnlockedVault;

use crate::error::MobileError;

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CodeSummary {
    pub id: String,
    pub title: String,
    pub subtitle: String,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct CurrentCode {
    pub code: String,
    pub seconds_left: u32,
    pub period: u32,
}

pub(crate) fn codes(vault: &UnlockedVault) -> Result<Vec<CodeSummary>, MobileError> {
    let mut listed = Vec::new();
    for summary in vault.snapshot().entries {
        let item = vault
            .open_item(&summary.id)
            .map_err(|_| MobileError::Internal)?;
        if let TaggedItem::Login(entry) = &*item {
            let usable = entry
                .totp
                .as_deref()
                .is_some_and(|seed| totp_from_value(seed).is_some());
            if usable {
                listed.push(CodeSummary {
                    id: entry.id.clone(),
                    title: entry.title.clone(),
                    subtitle: entry.username.clone(),
                });
            }
        }
    }
    listed.sort_by_cached_key(|code| (code.title.to_lowercase(), code.id.clone()));
    Ok(listed)
}

pub(crate) fn current_code(vault: &UnlockedVault, id: &str) -> Result<CurrentCode, MobileError> {
    let item = vault.open_item(id).map_err(|_| MobileError::ItemNotFound)?;
    let TaggedItem::Login(entry) = &*item else {
        return Err(MobileError::ItemNotFound);
    };
    let seed = entry.totp.as_deref().ok_or(MobileError::CodeUnavailable)?;
    let (code, seconds_left, period) = current_totp(seed).ok_or(MobileError::CodeUnavailable)?;
    Ok(CurrentCode {
        code,
        seconds_left: u32::try_from(seconds_left).map_err(|_| MobileError::Internal)?,
        period: u32::try_from(period).map_err(|_| MobileError::Internal)?,
    })
}

#[cfg(test)]
mod tests;
