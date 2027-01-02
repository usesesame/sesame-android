use std::sync::OnceLock;

use sesame_core::types::{VaultEntry, VaultPayload};

use crate::fixtures::{build_vault, FIXTURE_PASSWORD};
use crate::session::SessionCore;
use crate::test_support::TestDir;

mod commit;
mod errors;
mod formats;
mod keepass;
mod pending;
mod preview;

pub(super) const BITWARDEN_CSV: &str = include_str!("../../tests/fixtures/imports/bitwarden.csv");
pub(super) const CHROME_CSV: &str = include_str!("../../tests/fixtures/imports/chrome.csv");
pub(super) const LASTPASS_CSV: &str = include_str!("../../tests/fixtures/imports/lastpass.csv");

pub(super) const MIXED_EXPORT: &str = r#"{
  "encrypted": false,
  "folders": [{ "id": "f1", "name": "Harbor Desk" }],
  "items": [
    {
      "type": 1,
      "folderId": "f1",
      "name": "Mixed Login",
      "notes": "mixed-login-note",
      "login": {
        "username": "mixed.user@example.test",
        "password": "mixed-login-password",
        "totp": "JBSWY3DPEHPK3PXP",
        "uris": [{ "uri": "https://mixed.example.test/sign-in" }]
      },
      "fields": [{ "name": "Mixed extra", "value": "mixed-legacy-value", "type": 0 }]
    },
    { "type": 2, "name": "Mixed Note", "notes": "mixed-note-body", "fields": [] },
    {
      "type": 3,
      "name": "Mixed Card",
      "notes": "",
      "card": {
        "cardholderName": "Mixed Holder",
        "brand": "Visa",
        "number": "4111111111111111",
        "expMonth": "12",
        "expYear": "2031",
        "code": "321"
      },
      "fields": []
    },
    {
      "type": 4,
      "name": "Mixed Identity",
      "notes": "",
      "identity": {
        "firstName": "Marlow",
        "lastName": "Fennick",
        "email": "marlow@example.test",
        "city": "Harbor Town"
      },
      "fields": []
    },
    {
      "type": 5,
      "name": "Mixed Key",
      "notes": "",
      "sshKey": {
        "privateKey": "mixed-private-key-body",
        "publicKey": "ssh-ed25519 AAAAmixedpublickey mixed@example.test",
        "keyFingerprint": "SHA256:mixed"
      },
      "fields": []
    }
  ]
}"#;

pub(super) const MIXED_NEEDLES: [&str; 9] = [
    "Mixed Login",
    "mixed.user@example.test",
    "mixed-login-password",
    "mixed-login-note",
    "mixed-legacy-value",
    "mixed-private-key-body",
    "4111111111111111",
    "Harbor Desk",
    "Marlow",
];

pub(super) fn core_with(
    directory: &TestDir,
    change: impl FnOnce(&mut VaultPayload),
) -> SessionCore {
    let path = directory.path("vault.sesame");
    build_vault(&path, change).expect("built vault");
    SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

fn empty_bytes() -> &'static [u8] {
    static BYTES: OnceLock<Vec<u8>> = OnceLock::new();
    BYTES.get_or_init(|| {
        let directory = TestDir::new();
        let path = directory.path("empty.sesame");
        build_vault(&path, |_| {}).expect("empty vault");
        std::fs::read(path).expect("empty vault bytes")
    })
}

pub(super) fn empty_core(directory: &TestDir) -> SessionCore {
    let path = directory.path("vault.sesame");
    std::fs::write(&path, empty_bytes()).expect("vault file");
    SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

pub(super) fn reopened(directory: &TestDir) -> SessionCore {
    let path = directory.path("vault.sesame");
    SessionCore::open(&path.to_string_lossy(), FIXTURE_PASSWORD.as_bytes()).expect("reopened core")
}

pub(super) fn payload_of(core: &SessionCore) -> VaultPayload {
    (*core.open_payload().expect("payload")).clone()
}

pub(super) fn login_named(core: &SessionCore, title: &str) -> VaultEntry {
    payload_of(core)
        .entries
        .iter()
        .find(|entry| entry.title == title)
        .cloned()
        .unwrap_or_else(|| panic!("no login titled {title}"))
}

pub(super) fn item_count(core: &SessionCore) -> usize {
    let payload = payload_of(core);
    payload.entries.len()
        + payload.secure_notes.len()
        + payload.cards.len()
        + payload.identities.len()
        + payload.ssh_keys.len()
}
