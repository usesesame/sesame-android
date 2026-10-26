use std::path::Path;

use sesame_core::api::create_vault;
use sesame_core::storage::{
    commit_payload_change_without_previous, complete_recovery_setup_for_session,
};
use sesame_core::types::VaultEntry;
use sesame_core::UnlockedVault;

pub const FIXTURE_PASSWORD: &str = "fictional-otter-meadow-42";
pub const FIXTURE_VAULT_NAME: &str = "Fictional Vault";
pub const FIXTURE_FIRST_TITLE: &str = "Example Login";
pub const FIXTURE_FIRST_USERNAME: &str = "river.otter@example.test";
pub const FIXTURE_FIRST_URL: &str = "https://login.example.test";
pub const FIXTURE_FIRST_PASSWORD: &str = "Fictional-Pass-0001";

pub fn fixture_login_id(position: usize) -> String {
    format!("fictional-login-{position:04}")
}

pub fn fixture_login_password(position: usize) -> String {
    format!("Fictional-Pass-{position:04}")
}

fn fixture_entry(position: usize) -> VaultEntry {
    let mut entry = VaultEntry::default();
    entry.id = fixture_login_id(position);
    entry.revision = 1;
    if position == 1 {
        entry.title = FIXTURE_FIRST_TITLE.to_string();
        entry.username = FIXTURE_FIRST_USERNAME.to_string();
        entry.url = FIXTURE_FIRST_URL.to_string();
    } else {
        entry.title = format!("Fictional Service {position:04}");
        entry.username = format!("user{position:04}@example.test");
        entry.url = format!("https://service{position:04}.example.test");
    }
    entry.password = fixture_login_password(position);
    entry
}

pub fn build_fixture_vault(path: &Path, logins: usize) -> Result<(), String> {
    if logins == 0 {
        return Err("a fixture vault needs at least one login".to_string());
    }
    let (opened, recovery_kit) = create_vault(FIXTURE_PASSWORD, FIXTURE_VAULT_NAME)?;
    let mut session = UnlockedVault::from_opened(path.to_path_buf(), &opened)?;
    drop(opened);
    complete_recovery_setup_for_session(&mut session, &recovery_kit)?;
    let mut payload = (*session.open_payload()?).clone();
    payload.entries = (1..=logins).map(fixture_entry).collect();
    commit_payload_change_without_previous(&mut session, payload)
}
