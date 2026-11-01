use sesame_core::secret_fields::{secret_keys, secret_value};
use sesame_core::types::{
    Attachment, Card, CustomFieldEntry, CustomRecord, DocumentMetadata, Folder, Identity,
    LegacyField, SecureNote, SoftwareLicense, SshKey, TaggedItem, VaultEntry, VaultPayload,
    WifiNetwork,
};
use sesame_core::util::unix_timestamp;

pub(crate) use crate::drafts::ItemDraft;
use crate::drafts::{Draft, DraftField, DraftSecret};
use crate::error::{MobileError, ValidationReason};
use crate::fixtures::{build_vault, FIXTURE_PASSWORD};
use crate::search::{ItemKind, ItemSummary};
use crate::session::SessionCore;
use crate::test_support::TestDir;

pub(crate) const NOW: u64 = 1_800_000_000;
pub(crate) const OLD_CREATED: u64 = 1_600_000_000;
pub(crate) const OLD_USED: u64 = 1_700_000_100;
pub(crate) const OLD_PASSWORD_STAMP: u64 = 1_600_000_500;
pub(crate) const SEED: &str = "JBSWY3DPEHPK3PXP";
pub(crate) const OTHER_SEED: &str = "KRSXG5CTMVRXEZLU";
pub(crate) const FOLDER_ID: &str = "folder-a";
pub(crate) const SECOND_FOLDER_ID: &str = "folder-b";

pub(crate) const LOGIN_ID: &str = "login-a";
pub(crate) const IDENTITY_ID: &str = "identity-a";
pub(crate) const NOTE_ID: &str = "note-open";
pub(crate) const LOCKED_NOTE_ID: &str = "note-locked";
pub(crate) const CARD_ID: &str = "card-a";
pub(crate) const WIFI_ID: &str = "wifi-a";
pub(crate) const SSH_ID: &str = "ssh-a";
pub(crate) const LICENSE_ID: &str = "license-a";
pub(crate) const DOCUMENT_ID: &str = "doc-a";
pub(crate) const CUSTOM_ID: &str = "custom-a";

pub(crate) const OLD_LOGIN_PASSWORD: &str = "old-login-secret";
pub(crate) const OLD_BACKUP_CODE: &str = "old-backup-one";
pub(crate) const OLD_NOTE_BODY: &str = "old-locked-body";
pub(crate) const OLD_CARD_NUMBER: &str = "4111111111111111";
pub(crate) const OLD_CARD_CODE: &str = "123";
pub(crate) const OLD_WIFI_PASSWORD: &str = "old-wifi-secret";
pub(crate) const OLD_PRIVATE_KEY: &str = "old-private-key";
pub(crate) const OLD_PASSPHRASE: &str = "old-passphrase";
pub(crate) const OLD_LICENSE_KEY: &str = "OLD-LICENSE-KEY";
pub(crate) const OLD_DOCUMENT_NUMBER: &str = "OLD-DOC-1";
pub(crate) const OLD_CUSTOM_SECRET_ONE: &str = "old-custom-one";
pub(crate) const OLD_CUSTOM_SECRET_TWO: &str = "old-custom-two";

fn legacy(label: &str, value: &str, secret: bool) -> LegacyField {
    LegacyField {
        label: label.to_string(),
        value: value.to_string(),
        secret,
    }
}

macro_rules! lineage {
    ($item:expr) => {
        $item.revision = 3;
        $item.created_at = OLD_CREATED;
        $item.updated_at = OLD_CREATED + 10;
        $item.favourite = true;
        $item.last_used_at = Some(OLD_USED);
        $item.folder_id = Some(FOLDER_ID.to_string());
        $item.tags = vec!["old-tag".to_string()];
    };
}

pub(crate) fn seed_payload(payload: &mut VaultPayload) {
    payload.folders = vec![
        Folder {
            id: FOLDER_ID.to_string(),
            name: "Travel Desk".to_string(),
        },
        Folder {
            id: SECOND_FOLDER_ID.to_string(),
            name: "Household".to_string(),
        },
    ];

    let mut login = VaultEntry::default();
    login.id = LOGIN_ID.to_string();
    login.title = "Harbor Mail".to_string();
    login.url = "https://mail.example.test".to_string();
    login.urls = vec!["https://mail.example.test".to_string()];
    login.username = "river".to_string();
    login.password = OLD_LOGIN_PASSWORD.to_string();
    login.totp = Some(SEED.to_string());
    login.backup_codes = vec![OLD_BACKUP_CODE.to_string()];
    login.recovery_email = Some("recover@example.test".to_string());
    login.notes = Some("old notes".to_string());
    login.password_updated_at = OLD_PASSWORD_STAMP;
    login.import_source = Some("fictional-import".to_string());
    login.legacy_fields = vec![legacy("Old PIN", "legacy-secret", true)];
    lineage!(login);
    payload.entries.push(login);

    let mut identity = Identity::default();
    identity.id = IDENTITY_ID.to_string();
    identity.label = "Passport Profile".to_string();
    identity.full_name = "Marlow Fennick".to_string();
    identity.legacy_fields = vec![legacy("Old ID", "legacy-secret", true)];
    lineage!(identity);
    payload.identities.push(identity);

    let mut note = SecureNote::default();
    note.id = NOTE_ID.to_string();
    note.title = "Garden Plans".to_string();
    note.content = "old open body".to_string();
    note.legacy_fields = vec![legacy("Old note", "legacy-secret", true)];
    lineage!(note);
    payload.secure_notes.push(note);

    let mut locked = SecureNote::default();
    locked.id = LOCKED_NOTE_ID.to_string();
    locked.title = "Cellar Inventory".to_string();
    locked.content = OLD_NOTE_BODY.to_string();
    locked.locked = true;
    lineage!(locked);
    payload.secure_notes.push(locked);

    let mut card = Card::default();
    card.id = CARD_ID.to_string();
    card.title = "Travel Card".to_string();
    card.brand = "Fictional Visa".to_string();
    card.number = OLD_CARD_NUMBER.to_string();
    card.security_code = OLD_CARD_CODE.to_string();
    card.legacy_fields = vec![legacy("Old PIN", "legacy-secret", true)];
    lineage!(card);
    payload.cards.push(card);

    let mut wifi = WifiNetwork::default();
    wifi.id = WIFI_ID.to_string();
    wifi.title = "Home Router".to_string();
    wifi.ssid = "LanternNet".to_string();
    wifi.password = OLD_WIFI_PASSWORD.to_string();
    lineage!(wifi);
    payload.wifi_networks.push(wifi);

    let mut ssh = SshKey::default();
    ssh.id = SSH_ID.to_string();
    ssh.title = "Build Server".to_string();
    ssh.key_type = "ed25519".to_string();
    ssh.private_key = OLD_PRIVATE_KEY.to_string();
    ssh.passphrase = OLD_PASSPHRASE.to_string();
    lineage!(ssh);
    payload.ssh_keys.push(ssh);

    let mut license = SoftwareLicense::default();
    license.id = LICENSE_ID.to_string();
    license.title = "Editor Licence".to_string();
    license.product_name = "Quillwork Studio".to_string();
    license.license_key = OLD_LICENSE_KEY.to_string();
    lineage!(license);
    payload.software_licenses.push(license);

    let mut document = DocumentMetadata::default();
    document.id = DOCUMENT_ID.to_string();
    document.title = "Residence Permit".to_string();
    document.document_type = "Residence card".to_string();
    document.document_number = OLD_DOCUMENT_NUMBER.to_string();
    document.attachments = vec![Attachment {
        id: "attachment-1".to_string(),
        filename: "scan.pdf".to_string(),
        content_type: "application/pdf".to_string(),
        size: 4,
        data: vec![1, 2, 3, 4],
    }];
    lineage!(document);
    payload.documents.push(document);

    let mut custom = CustomRecord::default();
    custom.id = CUSTOM_ID.to_string();
    custom.title = "Locker Combination".to_string();
    custom.fields = vec![
        CustomFieldEntry {
            label: "Row".to_string(),
            value: "B4".to_string(),
            kind: "text".to_string(),
        },
        CustomFieldEntry {
            label: "Spare code".to_string(),
            value: OLD_CUSTOM_SECRET_ONE.to_string(),
            kind: "secret".to_string(),
        },
        CustomFieldEntry {
            label: "Main code".to_string(),
            value: OLD_CUSTOM_SECRET_TWO.to_string(),
            kind: "secret".to_string(),
        },
    ];
    lineage!(custom);
    payload.custom_records.push(custom);
}

pub(crate) fn vault_path(directory: &TestDir) -> String {
    directory
        .path("vault.sesame")
        .to_string_lossy()
        .into_owned()
}

pub(crate) fn writable_core_with(
    directory: &TestDir,
    change: impl FnOnce(&mut VaultPayload),
) -> SessionCore {
    let path = vault_path(directory);
    build_vault(std::path::Path::new(&path), |payload| {
        seed_payload(payload);
        change(payload);
    })
    .expect("seeded vault");
    SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

fn seeded_bytes() -> &'static [u8] {
    static BYTES: std::sync::OnceLock<Vec<u8>> = std::sync::OnceLock::new();
    BYTES.get_or_init(|| {
        let directory = TestDir::new();
        let path = directory.path("seed.sesame");
        build_vault(&path, seed_payload).expect("seeded vault");
        std::fs::read(path).expect("seeded bytes")
    })
}

pub(crate) fn writable_core(directory: &TestDir) -> SessionCore {
    let path = vault_path(directory);
    std::fs::write(&path, seeded_bytes()).expect("seeded vault file");
    SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

pub(crate) fn reopened(directory: &TestDir) -> SessionCore {
    SessionCore::open(&vault_path(directory), FIXTURE_PASSWORD.as_bytes()).expect("reopened core")
}

pub(crate) fn vault_bytes(directory: &TestDir) -> Vec<u8> {
    std::fs::read(directory.path("vault.sesame")).expect("vault bytes")
}

pub(crate) fn payload_of(core: &SessionCore) -> VaultPayload {
    (*core.open_payload().expect("payload")).clone()
}

pub(crate) fn stored(core: &SessionCore, id: &str) -> TaggedItem {
    payload_of(core)
        .active_item(id)
        .unwrap_or_else(|| panic!("no active item {id}"))
}

pub(crate) fn stored_login(core: &SessionCore, id: &str) -> VaultEntry {
    match &stored(core, id) {
        TaggedItem::Login(entry) => entry.clone(),
        _ => panic!("not a login"),
    }
}

pub(crate) fn history_len(core: &SessionCore, id: &str) -> usize {
    payload_of(core)
        .history
        .iter()
        .filter(|entry| entry.item.id() == id)
        .count()
}

pub(crate) fn old_timestamp_in_days(days: u64) -> u64 {
    unix_timestamp() - days * 24 * 60 * 60
}

impl ItemDraft {
    pub(crate) fn new(kind: ItemKind, title: &str) -> Self {
        Self {
            id: None,
            kind,
            expected_revision: None,
            title: title.to_string(),
            folder_id: None,
            tags: Vec::new(),
            fields: Vec::new(),
            secrets: Vec::new(),
            totp: None,
        }
    }

    pub(crate) fn edit(kind: ItemKind, id: &str, revision: u32, title: &str) -> Self {
        let mut draft = Self::new(kind, title);
        draft.id = Some(id.to_string());
        draft.expected_revision = Some(revision);
        draft
    }

    pub(crate) fn with_id(mut self, id: &str) -> Self {
        self.id = Some(id.to_string());
        self
    }

    pub(crate) fn with_folder(mut self, folder_id: &str) -> Self {
        self.folder_id = Some(folder_id.to_string());
        self
    }

    pub(crate) fn with_tags(mut self, tags: &[&str]) -> Self {
        self.tags = tags.iter().map(|tag| tag.to_string()).collect();
        self
    }

    pub(crate) fn with_field(mut self, key: &str, value: &str) -> Self {
        self.fields.push(DraftField {
            key: key.to_string(),
            value: value.to_string(),
        });
        self
    }

    pub(crate) fn with_secret(mut self, key: &str, value: &str) -> Self {
        self.secrets.push(DraftSecret {
            key: key.to_string(),
            value: Some(value.as_bytes().to_vec()),
        });
        self
    }

    pub(crate) fn with_secret_bytes(mut self, key: &str, value: Vec<u8>) -> Self {
        self.secrets.push(DraftSecret {
            key: key.to_string(),
            value: Some(value),
        });
        self
    }

    pub(crate) fn keeping(mut self, key: &str) -> Self {
        self.secrets.push(DraftSecret {
            key: key.to_string(),
            value: None,
        });
        self
    }

    pub(crate) fn keeping_empty(self, key: &str) -> Self {
        self.with_secret(key, "")
    }

    pub(crate) fn with_totp(mut self, value: &str) -> Self {
        self.totp = Some(value.as_bytes().to_vec());
        self
    }
}

pub(crate) fn text_of(length: usize) -> String {
    "a".repeat(length)
}

pub(crate) fn web_address_of(length: usize) -> String {
    let prefix = "https://example.test/";
    format!("{prefix}{}", "a".repeat(length - prefix.len()))
}

pub(crate) fn save(core: &mut SessionCore, draft: ItemDraft) -> Result<ItemSummary, MobileError> {
    core.save_item(Draft::from(draft), NOW)
}

pub(crate) fn invalid(reason: ValidationReason, field: &str) -> MobileError {
    MobileError::invalid(reason, field)
}

pub(crate) struct Snapshot {
    pub bytes: Vec<u8>,
    pub epoch: u64,
    pub items: Vec<ItemSummary>,
}

pub(crate) fn snapshot(core: &SessionCore, directory: &TestDir) -> Snapshot {
    Snapshot {
        bytes: vault_bytes(directory),
        epoch: core.epoch(),
        items: core.items(None).expect("items"),
    }
}

pub(crate) fn assert_untouched(core: &SessionCore, directory: &TestDir, before: &Snapshot) {
    assert_eq!(
        vault_bytes(directory),
        before.bytes,
        "the vault file changed"
    );
    assert_eq!(core.epoch(), before.epoch, "the epoch advanced");
    assert_eq!(core.items(None).expect("items"), before.items);
}

pub(crate) fn assert_rejected(
    core: &mut SessionCore,
    directory: &TestDir,
    draft: ItemDraft,
    expected: MobileError,
) {
    let before = snapshot(core, directory);
    let result = save(core, draft);
    assert_eq!(result.err(), Some(expected));
    assert_untouched(core, directory, &before);
}

pub(crate) fn state_of(core: &SessionCore) -> String {
    let payload = payload_of(core);
    let mut lines = vec![format!("revision {}", payload.revision)];
    for item in payload.item_views() {
        let metadata = item.metadata();
        lines.push(format!(
            "{}|{}|{}|{}|{}|{:?}|{:?}|{}",
            item.kind(),
            item.id(),
            crate::lineage::revision(&item),
            metadata.item_updated_at(),
            metadata.item_title(),
            metadata.item_tags(),
            metadata.item_folder_id(),
            metadata.item_favourite(),
        ));
    }
    for folder in &payload.folders {
        lines.push(format!("folder {}={}", folder.id, folder.name));
    }
    for trashed in &payload.trash {
        lines.push(format!(
            "trash {} {}",
            trashed.item.id(),
            trashed.deleted_at
        ));
    }
    for entry in &payload.history {
        lines.push(format!("history {} {}", entry.id, entry.item.id()));
    }
    lines.sort();
    lines.join("\n")
}

pub(crate) fn fingerprint(item: &TaggedItem) -> String {
    let metadata = item.metadata();
    let mut text = format!(
        "{}|{}|{}|{}|{}|{:?}|{:?}|{}|{:?}|{}",
        item.kind(),
        item.id(),
        crate::lineage::revision(item),
        crate::lineage::created_at(item),
        metadata.item_title(),
        metadata.item_tags(),
        metadata.item_folder_id(),
        metadata.item_favourite(),
        metadata.item_last_used_at(),
        metadata.item_updated_at(),
    );
    let preview = item.preview();
    text.push_str(&format!("|{}|{:?}", preview.title, preview.detail));
    for key in secret_keys(item) {
        let value = secret_value(item, &key);
        text.push_str(&format!("|{key}={:?}", value.as_deref()));
    }
    text
}

pub(crate) fn adjust(core: &mut SessionCore, change: impl FnOnce(&mut VaultPayload)) {
    let mut payload = payload_of(core);
    change(&mut payload);
    core.commit(payload).expect("adjusted payload");
}
