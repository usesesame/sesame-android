use std::time::{Duration, Instant};

use sesame_core::crypto::{bytes_match, unwrap_with_password};
use sesame_core::{UnlockedVault, WRAP_AAD};

use crate::error::MobileError;

pub(crate) const PRESENCE_LIFETIME: Duration = Duration::from_secs(120);
const FAILURES_BEFORE_COOLDOWN: u32 = 3;
const COOLDOWN_BASE: Duration = Duration::from_secs(5);
const COOLDOWN_CAP: Duration = Duration::from_secs(300);
const COOLDOWN_MAX_DOUBLINGS: u32 = 6;

struct Grant {
    epoch: u64,
    expires_at: Instant,
}

#[derive(Default)]
pub(crate) struct Presence {
    grant: Option<Grant>,
    failures: u32,
    cooldown_until: Option<Instant>,
}

impl Presence {
    pub(crate) fn require(&self, now: Instant, epoch: u64) -> Result<(), MobileError> {
        match &self.grant {
            Some(grant) if grant.epoch == epoch && grant.expires_at > now => Ok(()),
            _ if self.cooling_down(now) => Err(MobileError::PresenceCooldown),
            _ => Err(MobileError::PresenceRequired),
        }
    }

    pub(crate) fn ensure_not_cooling(&self, now: Instant) -> Result<(), MobileError> {
        if self.cooling_down(now) {
            Err(MobileError::PresenceCooldown)
        } else {
            Ok(())
        }
    }

    pub(crate) fn grant(&mut self, now: Instant, epoch: u64) -> Result<(), MobileError> {
        let expires_at = now
            .checked_add(PRESENCE_LIFETIME)
            .ok_or(MobileError::Internal)?;
        self.grant = Some(Grant { epoch, expires_at });
        self.failures = 0;
        self.cooldown_until = None;
        Ok(())
    }

    pub(crate) fn record_failure(&mut self, now: Instant) -> Result<(), MobileError> {
        self.failures = self.failures.saturating_add(1);
        if self.failures < FAILURES_BEFORE_COOLDOWN {
            return Ok(());
        }
        let doublings = (self.failures - FAILURES_BEFORE_COOLDOWN).min(COOLDOWN_MAX_DOUBLINGS);
        let wait = (COOLDOWN_BASE * (1_u32 << doublings)).min(COOLDOWN_CAP);
        self.cooldown_until = Some(now.checked_add(wait).ok_or(MobileError::Internal)?);
        self.grant = None;
        Ok(())
    }

    pub(crate) fn revoke(&mut self) {
        self.grant = None;
    }

    fn cooling_down(&self, now: Instant) -> bool {
        self.cooldown_until.is_some_and(|until| until > now)
    }
}

pub(crate) fn verify_master_password(
    vault: &UnlockedVault,
    secret: &str,
) -> Result<bool, MobileError> {
    let candidate = unwrap_with_password(secret, &vault.kdf, &vault.key_wrap, WRAP_AAD)
        .map_err(|_| MobileError::Internal)?;
    let Some(candidate) = candidate else {
        return Ok(false);
    };
    vault
        .expose_vault_key(|key| Ok(bytes_match(&candidate, key)))
        .map_err(|_| MobileError::Internal)
}

#[cfg(test)]
mod tests;
