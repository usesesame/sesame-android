use std::collections::{HashMap, HashSet};
use std::sync::OnceLock;

use sesame_core::password_analysis::{
    analyse_password, analyse_password_value, check_new_master_password,
    MIN_MASTER_PASSWORD_CHARACTERS,
};
use sesame_core::types::{VaultEntry, VaultPayload};
use sesame_core::UnlockedVault;
use zeroize::Zeroizing;

use crate::error::MobileError;
use crate::password::password_text;

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord, uniffi::Enum)]
pub enum FindingKind {
    Reused,
    CompromisedPattern,
    Weak,
    Common,
    Old,
}

impl FindingKind {
    const ORDER: [FindingKind; 5] = [
        FindingKind::Reused,
        FindingKind::CompromisedPattern,
        FindingKind::Weak,
        FindingKind::Common,
        FindingKind::Old,
    ];

    fn from_core(kind: &str) -> Option<Self> {
        match kind {
            "reused-password" => Some(Self::Reused),
            "compromised-pattern" => Some(Self::CompromisedPattern),
            "weak-password" => Some(Self::Weak),
            "common-password" => Some(Self::Common),
            "old-password" => Some(Self::Old),
            _ => None,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HealthItem {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub kinds: Vec<FindingKind>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HealthCategory {
    pub kind: FindingKind,
    pub count: u32,
    pub items: Vec<HealthItem>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct ReuseGroup {
    pub group: u32,
    pub item_ids: Vec<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct HealthReport {
    pub login_count: u32,
    pub clean_count: u32,
    pub categories: Vec<HealthCategory>,
    pub reuse_groups: Vec<ReuseGroup>,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct Strength {
    pub score: u8,
    pub kinds: Vec<FindingKind>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PolicyRule {
    TooShort,
    KnownPattern,
    TooWeak,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct PolicyResult {
    pub passed: bool,
    pub failed_rule: Option<PolicyRule>,
}

fn sort_key(entry: &VaultEntry) -> (String, &str) {
    (entry.title.to_lowercase(), entry.id.as_str())
}

fn count(length: usize) -> Result<u32, MobileError> {
    u32::try_from(length).map_err(|_| MobileError::Internal)
}

pub(crate) fn report_for(payload: &VaultPayload) -> Result<HealthReport, MobileError> {
    let mut by_password: HashMap<&str, Vec<&VaultEntry>> = HashMap::new();
    for entry in &payload.entries {
        if !entry.password.is_empty() {
            by_password
                .entry(entry.password.as_str())
                .or_default()
                .push(entry);
        }
    }

    let mut reuse_sets: Vec<Vec<&VaultEntry>> = by_password
        .into_values()
        .filter(|group| group.len() > 1)
        .collect();
    let reused_ids: HashSet<&str> = reuse_sets
        .iter()
        .flatten()
        .map(|entry| entry.id.as_str())
        .collect();
    for group in &mut reuse_sets {
        group.sort_by_cached_key(|entry| sort_key(entry));
    }
    reuse_sets.sort_by_cached_key(|group| sort_key(group[0]));
    let mut reuse_groups = Vec::with_capacity(reuse_sets.len());
    for (position, group) in reuse_sets.iter().enumerate() {
        reuse_groups.push(ReuseGroup {
            group: count(position + 1)?,
            item_ids: group.iter().map(|entry| entry.id.clone()).collect(),
        });
    }

    let mut entries: Vec<&VaultEntry> = payload.entries.iter().collect();
    entries.sort_by_cached_key(|entry| sort_key(entry));

    let mut buckets: Vec<Vec<HealthItem>> = FindingKind::ORDER.iter().map(|_| Vec::new()).collect();
    let mut clean = 0_usize;
    for entry in entries {
        let reused = reused_ids.contains(entry.id.as_str());
        let mut kinds: Vec<FindingKind> = analyse_password(entry, reused)
            .issues
            .iter()
            .filter_map(|issue| FindingKind::from_core(issue.kind))
            .collect();
        kinds.sort();
        kinds.dedup();
        if kinds.is_empty() {
            clean += 1;
            continue;
        }
        let item = HealthItem {
            id: entry.id.clone(),
            title: entry.title.clone(),
            subtitle: entry.username.clone(),
            kinds: kinds.clone(),
        };
        for kind in kinds {
            if let Some(position) = FindingKind::ORDER.iter().position(|known| *known == kind) {
                buckets[position].push(item.clone());
            }
        }
    }

    let mut categories = Vec::with_capacity(buckets.len());
    for (kind, items) in FindingKind::ORDER.iter().zip(buckets) {
        categories.push(HealthCategory {
            kind: *kind,
            count: count(items.len())?,
            items,
        });
    }
    Ok(HealthReport {
        login_count: count(payload.entries.len())?,
        clean_count: count(clean)?,
        categories,
        reuse_groups,
    })
}

pub(crate) fn health(vault: &UnlockedVault) -> Result<HealthReport, MobileError> {
    let payload = vault.open_payload().map_err(|_| MobileError::Internal)?;
    report_for(&payload)
}

fn typed_text(bytes: &[u8]) -> Result<&str, MobileError> {
    if bytes.is_empty() {
        return Ok("");
    }
    password_text(bytes)
}

pub(crate) fn strength_of(password: &[u8]) -> Result<Strength, MobileError> {
    let analysis = analyse_password_value(typed_text(password)?);
    let mut kinds: Vec<FindingKind> = analysis
        .issues
        .iter()
        .filter_map(|issue| FindingKind::from_core(issue.kind))
        .collect();
    kinds.sort();
    kinds.dedup();
    Ok(Strength {
        score: analysis.score,
        kinds,
    })
}

struct RuleMessages {
    too_short: Option<String>,
    known_pattern: Option<String>,
}

fn rule_messages() -> &'static RuleMessages {
    static MESSAGES: OnceLock<RuleMessages> = OnceLock::new();
    MESSAGES.get_or_init(|| RuleMessages {
        too_short: check_new_master_password("").err(),
        known_pattern: check_new_master_password(&"a".repeat(MIN_MASTER_PASSWORD_CHARACTERS)).err(),
    })
}

pub(crate) fn policy_for(password: &[u8]) -> Result<PolicyResult, MobileError> {
    let Err(message) = check_new_master_password(typed_text(password)?) else {
        return Ok(PolicyResult {
            passed: true,
            failed_rule: None,
        });
    };
    let messages = rule_messages();
    let rule = if messages.too_short.as_deref() == Some(message.as_str()) {
        PolicyRule::TooShort
    } else if messages.known_pattern.as_deref() == Some(message.as_str()) {
        PolicyRule::KnownPattern
    } else {
        PolicyRule::TooWeak
    };
    Ok(PolicyResult {
        passed: false,
        failed_rule: Some(rule),
    })
}

#[uniffi::export]
pub fn password_strength(password: Vec<u8>) -> Result<Strength, MobileError> {
    let password = Zeroizing::new(password);
    strength_of(&password)
}

#[uniffi::export]
pub fn check_master_password(password: Vec<u8>) -> Result<PolicyResult, MobileError> {
    let password = Zeroizing::new(password);
    policy_for(&password)
}

#[cfg(test)]
mod tests;
