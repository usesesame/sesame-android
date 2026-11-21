use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::types::{
    CustomFieldEntry, Identity, LegacyField, MatchRule, TaggedItem, VaultEntry, VaultPayload,
};
use sesame_mobile::fixtures::{build_vault, FIXTURE_PASSWORD};
use sesame_mobile::{
    import_pc_vault, import_vault, DraftField, DraftSecret, ItemDraft, ItemKind, MobileError,
    ReplaceCase, VaultSession,
};

const DESKTOP_0_5_3_PASSWORD: &str = "fictional master password 01";
const DESKTOP_0_5_3_KIT: &str = "8HXEV-Q435Q-5RLGX-D57GN-UH6XU";
const DESKTOP_0_5_3_VAULT_ID: &str = "BZF1Ft1TGFeWdcwF";
const PINNED_MTIME_SECONDS: u64 = 1_700_000_000;
const LOGIN_ID: &str = "format-11-login";
const IDENTITY_ID: &str = "format-11-identity";
const ALIAS_TOKEN: &str = "fictional-alias-token-0123456789";

fn desktop_0_5_3_bytes() -> Vec<u8> {
    fs::read(
        Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/compatibility/v0.5.3.sesame"),
    )
    .expect("desktop 0.5.3 fixture")
}

static COUNTER: AtomicU64 = AtomicU64::new(0);

struct Folder(PathBuf);

impl Folder {
    fn new(label: &str) -> Self {
        let path = std::env::temp_dir().join(format!(
            "sesame-mobile-format-{label}-{}-{}-{}",
            std::process::id(),
            COUNTER.fetch_add(1, Ordering::SeqCst),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        ));
        fs::create_dir_all(&path).expect("test folder");
        Self(path)
    }

    fn vault(&self) -> PathBuf {
        self.0.join("vault.sesame")
    }

    fn vault_text(&self) -> String {
        self.vault().to_string_lossy().into_owned()
    }

    fn place(&self, name: &str, bytes: &[u8]) -> PathBuf {
        let path = self.0.join(name);
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).expect("parent folder");
        }
        fs::write(&path, bytes).expect("file");
        fs::OpenOptions::new()
            .write(true)
            .open(&path)
            .expect("open")
            .set_modified(UNIX_EPOCH + Duration::from_secs(PINNED_MTIME_SECONDS))
            .expect("pin mtime");
        path
    }

    fn upgrade_copies(&self) -> Vec<PathBuf> {
        let Ok(entries) = fs::read_dir(self.0.join("backups")) else {
            return Vec::new();
        };
        let mut copies: Vec<PathBuf> = entries
            .flatten()
            .map(|entry| entry.path())
            .filter(|path| {
                path.file_name()
                    .and_then(|name| name.to_str())
                    .is_some_and(|name| name.starts_with("sesame-before-upgrade-"))
            })
            .collect();
        copies.sort();
        copies
    }
}

impl Drop for Folder {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[derive(Debug, PartialEq, Eq)]
enum Entry {
    File {
        bytes: Vec<u8>,
        modified: SystemTime,
    },
    Directory,
}

fn tree(root: &Path) -> BTreeMap<String, Entry> {
    let mut found = BTreeMap::new();
    let mut pending = vec![root.to_path_buf()];
    while let Some(folder) = pending.pop() {
        for entry in fs::read_dir(&folder).expect("listing").flatten() {
            let path = entry.path();
            let name = path
                .strip_prefix(root)
                .expect("inside")
                .to_string_lossy()
                .into_owned();
            let meta = fs::symlink_metadata(&path).expect("metadata");
            if meta.is_dir() {
                found.insert(name, Entry::Directory);
                pending.push(path);
            } else {
                found.insert(
                    name,
                    Entry::File {
                        bytes: fs::read(&path).expect("bytes"),
                        modified: meta.modified().expect("mtime"),
                    },
                );
            }
        }
    }
    found
}

fn format_of(path: &Path) -> u8 {
    VaultLoader::probe_format(&fs::read(path).expect("vault")).expect("format")
}

fn stored_payload(path: &Path, password: &str) -> VaultPayload {
    let opened = VaultLoader::load(
        &fs::read(path).expect("vault"),
        Credential::MasterPassword(password),
    )
    .expect("stored vault opens");
    assert!(!opened.migrated, "the stored vault still needs a migration");
    opened.payload.clone()
}

fn field(label: &str, value: &str, kind: &str) -> CustomFieldEntry {
    CustomFieldEntry {
        label: label.to_string(),
        value: value.to_string(),
        kind: kind.to_string(),
    }
}

fn format_11_payload(payload: &mut VaultPayload) {
    payload.folders = vec![sesame_core::types::Folder {
        id: "folder-harbor".to_string(),
        name: "Harbor".to_string(),
    }];
    let mut login = VaultEntry::default();
    login.id = LOGIN_ID.to_string();
    login.title = "Fictional Harbor Mail".to_string();
    login.url = "https://mail.example.test".to_string();
    login.urls = vec![
        "https://mail.example.test".to_string(),
        "https://webmail.example.test".to_string(),
    ];
    login.tags = vec!["harbor".to_string()];
    login.username = "river.otter".to_string();
    login.email = "river.otter@example.test".to_string();
    login.password = "Fictional-Harbor-Password-1".to_string();
    login.totp = Some("JBSWY3DPEHPK3PXP".to_string());
    login.backup_codes = vec!["fictional-code-1".to_string()];
    login.recovery_email = Some("recover@example.test".to_string());
    login.notes = Some("Fictional harbor notes".to_string());
    login.created_at = 1_700_000_000;
    login.updated_at = 1_700_000_100;
    login.password_updated_at = 1_700_000_050;
    login.revision = 3;
    login.favourite = true;
    login.last_used_at = Some(1_700_000_200);
    login.import_source = Some("fictional-import".to_string());
    login.custom_fields = vec![
        field("Member number", "fictional-member-77", "text"),
        field("Door code", "fictional-door-4321", "secret"),
    ];
    login.match_rule = MatchRule::Site;
    payload.entries = vec![login];
    let mut identity = Identity::default();
    identity.id = IDENTITY_ID.to_string();
    identity.label = "Fictional Passport".to_string();
    identity.full_name = "Marlow Fennick".to_string();
    identity.created_at = 1_700_000_000;
    identity.updated_at = 1_700_000_000;
    identity.revision = 1;
    identity.legacy_fields = vec![LegacyField {
        label: "Old ID".to_string(),
        value: "fictional-legacy-id".to_string(),
        secret: true,
    }];
    payload.identities = vec![identity];
    payload.never_save_sites = vec!["https://never.example.test".to_string()];
    payload.email_aliases = Some(
        sesame_core::EmailAliasSettings::validated(
            sesame_core::EmailAliasService::Addy,
            ALIAS_TOKEN,
            "anonaddy.me",
            true,
        )
        .expect("alias settings"),
    );
}

fn format_11_vault(folder: &Folder) -> Vec<u8> {
    build_vault(&folder.vault(), format_11_payload).expect("format 11 vault");
    assert_eq!(format_of(&folder.vault()), 11);
    fs::read(folder.vault()).expect("bytes")
}

fn login_of(payload: &VaultPayload) -> VaultEntry {
    payload
        .entries
        .iter()
        .find(|entry| entry.id == LOGIN_ID)
        .cloned()
        .expect("login")
}

fn json<T: serde::Serialize>(value: &T) -> serde_json::Value {
    serde_json::to_value(value).expect("json")
}

fn untouched(payload: &VaultPayload) -> serde_json::Value {
    let login = login_of(payload);
    serde_json::json!({
        "customFields": json(&login.custom_fields),
        "legacyFields": json(&login.legacy_fields),
        "matchRule": json(&login.match_rule),
        "importSource": login.import_source,
        "createdAt": login.created_at,
        "identities": json(&payload.identities),
        "neverSaveSites": payload.never_save_sites,
        "emailAliases": json(&payload.email_aliases),
        "vaultId": payload.vault_id,
    })
}

fn secret(key: &str, value: &str) -> DraftSecret {
    DraftSecret {
        key: key.to_string(),
        value: Some(value.as_bytes().to_vec()),
    }
}

fn text(key: &str, value: &str) -> DraftField {
    DraftField {
        key: key.to_string(),
        value: value.to_string(),
    }
}

fn every_editable_login_field(revision: u32) -> ItemDraft {
    ItemDraft {
        id: Some(LOGIN_ID.to_string()),
        kind: ItemKind::Login,
        expected_revision: Some(revision),
        title: "Fictional Harbor Mail edited".to_string(),
        folder_id: Some("folder-harbor".to_string()),
        tags: vec!["harbor".to_string(), "edited".to_string()],
        fields: vec![
            text("url", "https://mail2.example.test"),
            text("urls", "https://mail2.example.test"),
            text("urls", "https://webmail2.example.test"),
            text("username", "river.otter.two"),
            text("email", "river.two@example.test"),
            text("notes", "Fictional edited notes"),
            text("recoveryEmail", "recover2@example.test"),
            text("recoveryPhone", "+1 555 0100"),
            text("recoveryNotApplicable", "false"),
        ],
        secrets: vec![
            secret("password", "Fictional-Harbor-Password-2"),
            secret("backupCodes", "fictional-code-2"),
        ],
        totp: Some(b"KRSXG5CTMVRXEZLU".to_vec()),
    }
}

#[test]
fn a_desktop_0_5_3_vault_opens_with_every_expected_item() {
    let folder = Folder::new("open-0-5-3");
    let original = desktop_0_5_3_bytes();
    folder.place("vault.sesame", &original);
    assert_eq!(format_of(&folder.vault()), 10);

    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("the 0.5.3 vault unlocks");

    assert_eq!(session.vault_name().expect("name"), "Fictional Story Vault");
    assert_eq!(
        session.vault_id().expect("id").as_deref(),
        Some(DESKTOP_0_5_3_VAULT_ID)
    );
    for (kind, count) in [
        (ItemKind::Login, 2),
        (ItemKind::Identity, 1),
        (ItemKind::SecureNote, 1),
        (ItemKind::Card, 1),
        (ItemKind::WifiNetwork, 1),
        (ItemKind::SshKey, 1),
        (ItemKind::SoftwareLicense, 1),
        (ItemKind::Document, 1),
        (ItemKind::CustomRecord, 1),
    ] {
        assert_eq!(
            session.items(Some(kind)).expect("items").len(),
            count,
            "{kind:?}"
        );
        for item in session.items(Some(kind)).expect("items") {
            session.item_detail(item.id).expect("detail");
        }
    }
    let stored = stored_payload(&folder.vault(), DESKTOP_0_5_3_PASSWORD);
    assert_eq!(stored.trash.len(), 1);
    assert_eq!(stored.history.len(), 1);
    assert!(stored.trash.iter().all(|entry| match &entry.item {
        TaggedItem::Login(login) =>
            login.legacy_fields.is_empty() && login.custom_fields.len() == 1,
        _ => true,
    }));
    assert_eq!(session.folders().expect("folders").len(), 2);

    let detail = session
        .item_detail("login-alpha".to_string())
        .expect("login");
    let membership = detail
        .fields
        .iter()
        .find(|field| field.label == "Membership number")
        .expect("the moved text field is shown");
    assert!(membership.key.starts_with("field:"));
    let door = detail
        .secrets
        .iter()
        .find(|slot| slot.label == "Door code")
        .expect("the moved secret field is a reveal slot");
    assert!(door.filled);
    assert!(!detail.fields.iter().any(|field| field.label == "Door code"));
    session
        .grant_presence(DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec())
        .expect("presence");
    let revealed = session
        .reveal_field("login-alpha".to_string(), ItemKind::Login, door.key.clone())
        .expect("revealed");
    assert!(!revealed.is_empty());
}

#[test]
fn a_desktop_0_5_3_vault_opens_with_its_recovery_kit_and_upgrades_the_same_way() {
    let folder = Folder::new("kit-0-5-3");
    let original = desktop_0_5_3_bytes();
    folder.place("vault.sesame", &original);

    let session =
        VaultSession::unlock_recovery(folder.vault_text(), DESKTOP_0_5_3_KIT.as_bytes().to_vec())
            .expect("the kit unlocks");

    assert_eq!(session.vault_name().expect("name"), "Fictional Story Vault");
    assert_eq!(format_of(&folder.vault()), 11);
    let copies = folder.upgrade_copies();
    assert_eq!(copies.len(), 1);
    assert_eq!(fs::read(&copies[0]).expect("copy"), original);
}

#[test]
fn a_format_11_vault_reads_every_item_and_round_trips_an_edit() {
    let folder = Folder::new("format-11");
    let original = format_11_vault(&folder);
    let before = stored_payload(&folder.vault(), FIXTURE_PASSWORD);

    let session = VaultSession::unlock(folder.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec())
        .expect("unlocked");
    assert_eq!(fs::read(folder.vault()).expect("bytes"), original);
    assert!(folder.upgrade_copies().is_empty());

    let detail = session.item_detail(LOGIN_ID.to_string()).expect("login");
    assert_eq!(detail.revision, 3);
    assert!(detail
        .fields
        .iter()
        .any(|field| field.key == "field:0" && field.value == "fictional-member-77"));
    assert!(detail
        .secrets
        .iter()
        .any(|slot| slot.key == "field:1" && slot.label == "Door code" && slot.filled));
    let identity = session
        .item_detail(IDENTITY_ID.to_string())
        .expect("identity");
    assert!(identity.secrets.iter().any(|slot| slot.key == "legacy:0"));

    session
        .save_item(every_editable_login_field(3))
        .expect("edited");
    session.lock();
    let reopened = VaultSession::unlock(folder.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec())
        .expect("reopened");
    let edited = reopened.item_detail(LOGIN_ID.to_string()).expect("login");
    assert_eq!(edited.title, "Fictional Harbor Mail edited");
    assert_eq!(edited.revision, 4);

    let after = stored_payload(&folder.vault(), FIXTURE_PASSWORD);
    assert_eq!(format_of(&folder.vault()), 11);
    assert_eq!(untouched(&after), untouched(&before));
    let login = login_of(&after);
    assert_eq!(login.username, "river.otter.two");
    assert_eq!(login.email, "river.two@example.test");
    assert_eq!(login.password, "Fictional-Harbor-Password-2");
    assert_eq!(login.backup_codes, ["fictional-code-2"]);
    assert_eq!(login.totp.as_deref(), Some("KRSXG5CTMVRXEZLU"));
    assert_eq!(login.recovery_phone.as_deref(), Some("+1 555 0100"));
    assert!(login.favourite);
    assert_eq!(login.last_used_at, Some(1_700_000_200));
    let history = after
        .history
        .iter()
        .find_map(|entry| match &entry.item {
            TaggedItem::Login(previous) if previous.id == LOGIN_ID => Some(previous.clone()),
            _ => None,
        })
        .expect("the edit captured the previous version");
    assert_eq!(json(&history.custom_fields), json(&login.custom_fields));
    assert_eq!(history.match_rule, MatchRule::Site);
    assert_eq!(history.password, "Fictional-Harbor-Password-1");
}

type Step = Box<dyn Fn(&VaultSession)>;

#[test]
fn moving_trashing_restoring_and_bookkeeping_keep_format_11_login_data() {
    let folder = Folder::new("format-11-moves");
    format_11_vault(&folder);
    let before = untouched(&stored_payload(&folder.vault(), FIXTURE_PASSWORD));
    let session = VaultSession::unlock(folder.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec())
        .expect("unlocked");
    let created = session
        .create_folder("Fictional Archive".to_string())
        .expect("folder");

    let steps: Vec<(&str, Step)> = vec![
        (
            "move",
            Box::new(move |session| {
                session
                    .set_item_folder(LOGIN_ID.to_string(), Some(created.id.clone()))
                    .expect("moved")
            }),
        ),
        (
            "favourite",
            Box::new(|session| {
                session
                    .set_favourite(LOGIN_ID.to_string(), false)
                    .expect("favourite")
            }),
        ),
        (
            "tag",
            Box::new(|session| {
                session
                    .add_tag(LOGIN_ID.to_string(), "moved".to_string())
                    .expect("tag")
            }),
        ),
        (
            "copy",
            Box::new(|session| {
                session
                    .record_item_use(LOGIN_ID.to_string())
                    .expect("recorded use")
            }),
        ),
        (
            "trash",
            Box::new(|session| {
                let revision = session
                    .item_detail(LOGIN_ID.to_string())
                    .expect("detail")
                    .revision;
                session
                    .delete_item(LOGIN_ID.to_string(), revision)
                    .expect("trashed")
            }),
        ),
        (
            "restore",
            Box::new(|session| {
                session
                    .restore_item(LOGIN_ID.to_string())
                    .expect("restored");
            }),
        ),
    ];
    for (name, step) in steps {
        step(&session);
        let stored = stored_payload(&folder.vault(), FIXTURE_PASSWORD);
        if name == "trash" {
            let trashed = stored
                .trash
                .iter()
                .find_map(|entry| match &entry.item {
                    TaggedItem::Login(login) if login.id == LOGIN_ID => Some(login.clone()),
                    _ => None,
                })
                .expect("trashed login");
            assert_eq!(trashed.custom_fields.len(), 2, "{name}");
            assert_eq!(trashed.match_rule, MatchRule::Site, "{name}");
            continue;
        }
        assert_eq!(untouched(&stored), before, "{name}");
    }
}

#[test]
fn the_first_unlock_keeps_one_byte_identical_copy_before_rewriting_the_vault() {
    let folder = Folder::new("upgrade-copy");
    let original = desktop_0_5_3_bytes();
    folder.place("vault.sesame", &original);

    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");

    assert_eq!(format_of(&folder.vault()), 11);
    assert_ne!(fs::read(folder.vault()).expect("vault"), original);
    let copies = folder.upgrade_copies();
    assert_eq!(copies.len(), 1);
    assert_eq!(fs::read(&copies[0]).expect("copy"), original);
    assert_eq!(copies[0].parent(), Some(folder.0.join("backups").as_path()));
    let listed = session.safety_copies().expect("copies");
    assert_eq!(listed.len(), 1);
    assert_eq!(listed[0].reason, "upgrade");
    assert_eq!(listed[0].size_bytes, original.len() as u64);
    let upgraded = stored_payload(&folder.vault(), DESKTOP_0_5_3_PASSWORD);
    let login = upgraded
        .entries
        .iter()
        .find(|entry| entry.id == "login-alpha")
        .expect("login");
    assert!(login.legacy_fields.is_empty());
    assert_eq!(login.custom_fields.len(), 2);
}

#[test]
fn later_saves_and_another_unlock_keep_exactly_one_upgrade_copy() {
    let folder = Folder::new("upgrade-once");
    let original = desktop_0_5_3_bytes();
    folder.place("vault.sesame", &original);
    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    for value in [true, false, true] {
        session
            .set_favourite("login-alpha".to_string(), value)
            .expect("saved");
    }
    session.lock();
    let again = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked again");
    again
        .set_favourite("login-alpha".to_string(), false)
        .expect("saved again");

    let copies = folder.upgrade_copies();
    assert_eq!(copies.len(), 1);
    assert_eq!(fs::read(&copies[0]).expect("copy"), original);
    assert_eq!(again.safety_copies().expect("copies").len(), 1);
}

#[test]
fn an_upgrade_that_cannot_keep_its_copy_refuses_the_unlock_and_changes_nothing() {
    let folder = Folder::new("upgrade-blocked");
    let original = desktop_0_5_3_bytes();
    folder.place("vault.sesame", &original);
    folder.place("backups", b"a file where the backup folder belongs");
    let before = tree(&folder.0);

    let refused = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    );

    assert!(matches!(refused, Err(MobileError::UpgradeNotSaved)));
    assert_eq!(tree(&folder.0), before);
    assert_eq!(fs::read(folder.vault()).expect("vault"), original);
}

#[test]
fn removing_the_local_vault_removes_the_upgrade_copy_with_it() {
    let folder = Folder::new("upgrade-remove");
    folder.place("vault.sesame", &desktop_0_5_3_bytes());
    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    assert_eq!(folder.upgrade_copies().len(), 1);

    session
        .delete_local_vault(DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(), None)
        .expect("removed");

    assert!(!folder.0.exists());
}

#[test]
fn the_upgrade_copy_restores_through_the_safety_copy_check() {
    let folder = Folder::new("upgrade-restore");
    folder.place("vault.sesame", &desktop_0_5_3_bytes());
    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");
    let name = session.safety_copies().expect("copies")[0].name.clone();

    let inspection = session
        .inspect_safety_copy(name, DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec())
        .expect("inspected");

    assert!(inspection.same_vault);
    assert_eq!(inspection.vault_name, "Fictional Story Vault");
    session.cancel_replace();
}

#[test]
fn the_upgrade_save_keeps_the_pc_baseline_so_the_phone_does_not_look_changed() {
    let folder = Folder::new("upgrade-baseline");
    let source = desktop_0_5_3_bytes();
    import_pc_vault(
        source.clone(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
        folder.vault_text(),
        DESKTOP_0_5_3_VAULT_ID.to_string(),
    )
    .expect("imported from the PC");
    let baseline = fs::read_to_string(folder.0.join("vault.baseline")).expect("baseline");
    let set_at = baseline.lines().nth(2).expect("set at").to_string();

    let session = VaultSession::unlock(
        folder.vault_text(),
        DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlocked");

    assert_eq!(format_of(&folder.vault()), 11);
    let status = session.backup_status().expect("status");
    assert!(status.baseline_known);
    assert!(!status.changed_on_phone);
    let carried = fs::read_to_string(folder.0.join("vault.baseline")).expect("baseline");
    assert_eq!(carried.lines().nth(2), Some(set_at.as_str()));
    let inspection = session
        .inspect_pc_backup(
            source,
            DESKTOP_0_5_3_PASSWORD.as_bytes().to_vec(),
            DESKTOP_0_5_3_VAULT_ID.to_string(),
        )
        .expect("inspected");
    assert_eq!(inspection.case, ReplaceCase::SameVault);
    assert!(!inspection.changed_on_phone);
    session.cancel_replace();

    session
        .set_favourite("login-alpha".to_string(), true)
        .expect("a real edit");
    assert!(session.backup_status().expect("status").changed_on_phone);
}

fn newer_format(bytes: &[u8]) -> Vec<u8> {
    let mut value: serde_json::Value = serde_json::from_slice(bytes).expect("vault json");
    value["formatVersion"] = serde_json::json!(12);
    serde_json::to_vec(&value).expect("newer bytes")
}

fn corrupted(bytes: &[u8]) -> Vec<u8> {
    let mut value: serde_json::Value = serde_json::from_slice(bytes).expect("vault json");
    let ciphertext = value["payload"]["ciphertext"]
        .as_str()
        .expect("ciphertext")
        .to_string();
    let mut chars: Vec<char> = ciphertext.chars().collect();
    let middle = chars.len() / 2;
    chars[middle] = if chars[middle] == 'A' { 'B' } else { 'A' };
    value["payload"]["ciphertext"] = serde_json::json!(chars.into_iter().collect::<String>());
    serde_json::to_vec(&value).expect("corrupted bytes")
}

fn assert_every_entry_point_refuses(label: &str, bad: &[u8], expected: &[MobileError]) {
    let refused = |result: Result<(), MobileError>, entry: &str| {
        let error = result.expect_err(entry);
        assert!(expected.contains(&error), "{label} {entry} gave {error:?}");
    };

    let folder = Folder::new("refuse-unlock");
    folder.place("vault.sesame", bad);
    let before = tree(&folder.0);
    refused(
        VaultSession::unlock(folder.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec()).map(|_| ()),
        "unlock",
    );
    refused(
        VaultSession::unlock_recovery(
            folder.vault_text(),
            b"AAAAA-AAAAA-AAAAA-AAAAA-AAAAA".to_vec(),
        )
        .map(|_| ()),
        "recovery unlock",
    );
    assert_eq!(tree(&folder.0), before, "{label} unlock");

    let destination = Folder::new("refuse-import");
    let before = tree(&destination.0);
    refused(
        import_vault(
            bad.to_vec(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
            destination.vault_text(),
        )
        .map(|_| ()),
        "import",
    );
    refused(
        import_pc_vault(
            bad.to_vec(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
            destination.vault_text(),
            "fictional-vault-id".to_string(),
        )
        .map(|_| ()),
        "pc import",
    );
    assert_eq!(tree(&destination.0), before, "{label} import");

    let phone = Folder::new("refuse-backups");
    build_vault(&phone.vault(), |_| {}).expect("phone vault");
    let session = VaultSession::unlock(phone.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec())
        .expect("phone unlocked");
    let vault_id = session.vault_id().expect("id").expect("vault id");
    phone.place(
        "backups/sesame-before-restore-1700000000-fictional.sesame",
        bad,
    );
    let before = tree(&phone.0);
    refused(
        session
            .inspect_backup(bad.to_vec(), FIXTURE_PASSWORD.as_bytes().to_vec())
            .map(|_| ()),
        "backup inspection",
    );
    refused(
        session
            .inspect_pc_backup(bad.to_vec(), FIXTURE_PASSWORD.as_bytes().to_vec(), vault_id)
            .map(|_| ()),
        "pc snapshot inspection",
    );
    refused(
        session
            .inspect_safety_copy(
                "sesame-before-restore-1700000000-fictional.sesame".to_string(),
                FIXTURE_PASSWORD.as_bytes().to_vec(),
            )
            .map(|_| ()),
        "safety copy inspection",
    );
    assert!(matches!(
        session.replace_from_backup("any-token".to_string(), ReplaceCase::SameVault),
        Err(MobileError::BackupStale)
    ));
    assert_eq!(tree(&phone.0), before, "{label} backups");
}

#[test]
fn a_vault_from_a_newer_format_is_refused_everywhere_without_a_write() {
    let source = Folder::new("newer-source");
    let bytes = newer_format(&format_11_vault(&source));
    assert_every_entry_point_refuses(
        "newer",
        &bytes,
        &[
            MobileError::VaultNewerFormat,
            MobileError::BackupNewerFormat,
        ],
    );
    let folder = Folder::new("newer-message");
    folder.place("vault.sesame", &bytes);
    assert!(matches!(
        VaultSession::unlock(folder.vault_text(), FIXTURE_PASSWORD.as_bytes().to_vec()),
        Err(MobileError::VaultNewerFormat)
    ));
}

#[test]
fn a_truncated_format_11_vault_is_refused_everywhere_without_a_write() {
    let source = Folder::new("truncated-source");
    let bytes = format_11_vault(&source);
    assert_every_entry_point_refuses(
        "truncated",
        &bytes[..bytes.len() - 1],
        &[
            MobileError::VaultDamaged,
            MobileError::UnlockFailed,
            MobileError::WrongRecoveryKit,
            MobileError::BackupUnreadable,
        ],
    );
}

#[test]
fn a_corrupted_format_11_vault_is_refused_everywhere_without_a_write() {
    let source = Folder::new("corrupted-source");
    let bytes = corrupted(&format_11_vault(&source));
    assert_every_entry_point_refuses(
        "corrupted",
        &bytes,
        &[
            MobileError::VaultDamaged,
            MobileError::UnlockFailed,
            MobileError::WrongRecoveryKit,
            MobileError::BackupUnreadable,
        ],
    );
}
