use std::path::Path;
use std::time::{Duration, Instant};

use sesame_core::api::create_vault;
use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::storage::{
    commit_payload_change_without_previous, complete_recovery_setup_for_session,
    persist_session_without_previous,
};
use sesame_core::types::{
    Attachment, Card, CustomFieldEntry, CustomRecord, DocumentMetadata, Folder, Identity,
    LegacyField, SecureNote, SoftwareLicense, SshKey, VaultEntry, VaultPayload, WifiNetwork,
};
use sesame_core::UnlockedVault;

use crate::search::SearchIndex;
use crate::session::open_vault;

pub const FIXTURE_PASSWORD: &str = "fictional-otter-meadow-42";
pub const FIXTURE_VAULT_NAME: &str = "Fictional Vault";
pub const FIXTURE_FIRST_TITLE: &str = "Example Login";
pub const FIXTURE_FIRST_USERNAME: &str = "river.otter@example.test";
pub const FIXTURE_FIRST_URL: &str = "https://login.example.test";
pub const FIXTURE_FIRST_PASSWORD: &str = "Fictional-Pass-0001";

pub const NEEDLE_LOGIN_NOTES: &str = "needleloginnotes";
pub const NEEDLE_LOGIN_PASSWORD: &str = "needleloginpassword";
pub const NEEDLE_LOGIN_TOTP: &str = "needlelogintotp";
pub const NEEDLE_LOGIN_BACKUP_CODE: &str = "needleloginbackupcode";
pub const NEEDLE_LOGIN_RECOVERY_EMAIL: &str = "needleloginrecoveryemail";
pub const NEEDLE_LOGIN_RECOVERY_PHONE: &str = "needleloginrecoveryphone";
pub const NEEDLE_LOGIN_EXTRA_URL: &str = "needleloginextraurl";
pub const NEEDLE_LOGIN_URL_PATH: &str = "needleloginurlpath";
pub const NEEDLE_LOGIN_IMPORT_SOURCE: &str = "needleloginimportsource";
pub const NEEDLE_LOGIN_LEGACY_FIELD: &str = "needleloginlegacyfield";
pub const NEEDLE_IDENTITY_ADDRESS_LINE1: &str = "needleidentityaddressone";
pub const NEEDLE_IDENTITY_ADDRESS_LINE2: &str = "needleidentityaddresstwo";
pub const NEEDLE_IDENTITY_REGION: &str = "needleidentityregion";
pub const NEEDLE_IDENTITY_POSTAL_CODE: &str = "needleidentitypostalcode";
pub const NEEDLE_IDENTITY_LEGACY_FIELD: &str = "needleidentitylegacyfield";
pub const NEEDLE_SECURE_NOTE_CONTENT: &str = "needlesecurenotecontent";
pub const NEEDLE_LOCKED_SECURE_NOTE_CONTENT: &str = "needlelockedsecurenotecontent";
pub const NEEDLE_SECURE_NOTE_LEGACY_FIELD: &str = "needlesecurenotelegacyfield";
pub const NEEDLE_CARD_NUMBER: &str = "needlecardnumber";
pub const NEEDLE_CARD_SECURITY_CODE: &str = "needlecardsecuritycode";
pub const NEEDLE_CARD_NOTES: &str = "needlecardnotes";
pub const NEEDLE_CARD_EXPIRY_MONTH: &str = "needlecardexpirymonth";
pub const NEEDLE_CARD_EXPIRY_YEAR: &str = "needlecardexpiryyear";
pub const NEEDLE_CARD_LEGACY_FIELD: &str = "needlecardlegacyfield";
pub const NEEDLE_WIFI_PASSWORD: &str = "needlewifipassword";
pub const NEEDLE_WIFI_NOTES: &str = "needlewifinotes";
pub const NEEDLE_WIFI_SECURITY_TYPE: &str = "needlewifisecuritytype";
pub const NEEDLE_SSH_PRIVATE_KEY: &str = "needlesshprivatekey";
pub const NEEDLE_SSH_PUBLIC_KEY: &str = "needlesshpublickey";
pub const NEEDLE_SSH_PASSPHRASE: &str = "needlesshpassphrase";
pub const NEEDLE_SSH_NOTES: &str = "needlesshnotes";
pub const NEEDLE_LICENSE_KEY: &str = "needlelicensekey";
pub const NEEDLE_LICENSE_NOTES: &str = "needlelicensenotes";
pub const NEEDLE_LICENSE_PURCHASE_DATE: &str = "needlelicensepurchasedate";
pub const NEEDLE_DOCUMENT_NUMBER: &str = "needledocumentnumber";
pub const NEEDLE_DOCUMENT_NOTES: &str = "needledocumentnotes";
pub const NEEDLE_DOCUMENT_ISSUE_DATE: &str = "needledocumentissuedate";
pub const NEEDLE_DOCUMENT_EXPIRY_DATE: &str = "needledocumentexpirydate";
pub const NEEDLE_DOCUMENT_ATTACHMENT_NAME: &str = "needledocumentattachmentname";
pub const NEEDLE_CUSTOM_FIELD_VALUE: &str = "needlecustomfieldvalue";
pub const NEEDLE_CUSTOM_SECRET_FIELD_VALUE: &str = "needlecustomsecretfieldvalue";
pub const NEEDLE_CUSTOM_FIELD_KIND: &str = "needlecustomfieldkind";
pub const NEEDLE_CUSTOM_NOTES: &str = "needlecustomnotes";

pub const EXCLUDED_NEEDLES: [&str; 43] = [
    NEEDLE_LOGIN_NOTES,
    NEEDLE_LOGIN_PASSWORD,
    NEEDLE_LOGIN_TOTP,
    NEEDLE_LOGIN_BACKUP_CODE,
    NEEDLE_LOGIN_RECOVERY_EMAIL,
    NEEDLE_LOGIN_RECOVERY_PHONE,
    NEEDLE_LOGIN_EXTRA_URL,
    NEEDLE_LOGIN_URL_PATH,
    NEEDLE_LOGIN_IMPORT_SOURCE,
    NEEDLE_LOGIN_LEGACY_FIELD,
    NEEDLE_IDENTITY_ADDRESS_LINE1,
    NEEDLE_IDENTITY_ADDRESS_LINE2,
    NEEDLE_IDENTITY_REGION,
    NEEDLE_IDENTITY_POSTAL_CODE,
    NEEDLE_IDENTITY_LEGACY_FIELD,
    NEEDLE_SECURE_NOTE_CONTENT,
    NEEDLE_LOCKED_SECURE_NOTE_CONTENT,
    NEEDLE_SECURE_NOTE_LEGACY_FIELD,
    NEEDLE_CARD_NUMBER,
    NEEDLE_CARD_SECURITY_CODE,
    NEEDLE_CARD_NOTES,
    NEEDLE_CARD_EXPIRY_MONTH,
    NEEDLE_CARD_EXPIRY_YEAR,
    NEEDLE_CARD_LEGACY_FIELD,
    NEEDLE_WIFI_PASSWORD,
    NEEDLE_WIFI_NOTES,
    NEEDLE_WIFI_SECURITY_TYPE,
    NEEDLE_SSH_PRIVATE_KEY,
    NEEDLE_SSH_PUBLIC_KEY,
    NEEDLE_SSH_PASSPHRASE,
    NEEDLE_SSH_NOTES,
    NEEDLE_LICENSE_KEY,
    NEEDLE_LICENSE_NOTES,
    NEEDLE_LICENSE_PURCHASE_DATE,
    NEEDLE_DOCUMENT_NUMBER,
    NEEDLE_DOCUMENT_NOTES,
    NEEDLE_DOCUMENT_ISSUE_DATE,
    NEEDLE_DOCUMENT_EXPIRY_DATE,
    NEEDLE_DOCUMENT_ATTACHMENT_NAME,
    NEEDLE_CUSTOM_FIELD_VALUE,
    NEEDLE_CUSTOM_SECRET_FIELD_VALUE,
    NEEDLE_CUSTOM_FIELD_KIND,
    NEEDLE_CUSTOM_NOTES,
];

pub const ALL_KINDS_LOGIN_ID: &str = "kind-login";
pub const ALL_KINDS_IDENTITY_ID: &str = "kind-identity";
pub const ALL_KINDS_SECURE_NOTE_ID: &str = "kind-secure-note";
pub const ALL_KINDS_LOCKED_SECURE_NOTE_ID: &str = "kind-locked-secure-note";
pub const ALL_KINDS_CARD_ID: &str = "kind-card";
pub const ALL_KINDS_WIFI_ID: &str = "kind-wifi";
pub const ALL_KINDS_SSH_KEY_ID: &str = "kind-ssh-key";
pub const ALL_KINDS_LICENSE_ID: &str = "kind-license";
pub const ALL_KINDS_DOCUMENT_ID: &str = "kind-document";
pub const ALL_KINDS_CUSTOM_RECORD_ID: &str = "kind-custom-record";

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

pub fn build_vault(path: &Path, change: impl FnOnce(&mut VaultPayload)) -> Result<(), String> {
    let (opened, recovery_kit) = create_vault(FIXTURE_PASSWORD, FIXTURE_VAULT_NAME)?;
    let mut session = UnlockedVault::from_opened(path.to_path_buf(), &opened)?;
    drop(opened);
    complete_recovery_setup_for_session(&mut session, &recovery_kit)?;
    let mut payload = (*session.open_payload()?).clone();
    change(&mut payload);
    commit_payload_change_without_previous(&mut session, payload)?;
    drop(session);
    settle_written_vault(path)
}

fn settle_written_vault(path: &Path) -> Result<(), String> {
    let bytes = VaultLoader::read_bytes(path).map_err(|failure| failure.to_string())?;
    let opened = VaultLoader::load(&bytes, Credential::MasterPassword(FIXTURE_PASSWORD))
        .map_err(|failure| failure.to_string())?;
    if !opened.migrated {
        return Ok(());
    }
    let mut session = UnlockedVault::from_opened(path.to_path_buf(), &opened)?;
    drop(opened);
    persist_session_without_previous(&mut session)
}

pub fn build_fixture_vault(path: &Path, logins: usize) -> Result<(), String> {
    if logins == 0 {
        return Err("a fixture vault needs at least one login".to_string());
    }
    build_vault(path, |payload| {
        payload.entries = (1..=logins).map(fixture_entry).collect();
    })
}

pub fn build_all_kinds_vault(path: &Path) -> Result<(), String> {
    build_vault(path, add_all_kinds)
}

pub fn build_mixed_vault(path: &Path, items: usize) -> Result<(), String> {
    if items == 0 {
        return Err("a mixed vault needs at least one item".to_string());
    }
    build_vault(path, |payload| add_mixed_items(payload, items))
}

pub fn measure_index_build(path: &Path) -> Result<Duration, String> {
    let vault = open_vault(path, FIXTURE_PASSWORD.as_bytes()).map_err(|error| error.to_string())?;
    let started = Instant::now();
    let index = SearchIndex::from_vault(&vault).map_err(|error| error.to_string())?;
    let elapsed = started.elapsed();
    drop(index);
    Ok(elapsed)
}

fn legacy_field(value: &str) -> LegacyField {
    LegacyField {
        label: "Imported field".to_string(),
        value: value.to_string(),
        secret: true,
    }
}

pub fn add_all_kinds(payload: &mut VaultPayload) {
    payload.folders = vec![Folder {
        id: "folder-travel".to_string(),
        name: "Travel Desk".to_string(),
    }];

    let mut login = VaultEntry::default();
    login.id = ALL_KINDS_LOGIN_ID.to_string();
    login.revision = 1;
    login.title = "Harbor Mail".to_string();
    login.username = "river.otter".to_string();
    login.email = "river@mailbox.example.test".to_string();
    login.url = format!("https://www.mail.example.test/inbox/{NEEDLE_LOGIN_URL_PATH}?view=all");
    login.urls = vec![format!(
        "https://spare.example.test/{NEEDLE_LOGIN_EXTRA_URL}"
    )];
    login.password = NEEDLE_LOGIN_PASSWORD.to_string();
    login.totp = Some(NEEDLE_LOGIN_TOTP.to_string());
    login.backup_codes = vec![NEEDLE_LOGIN_BACKUP_CODE.to_string()];
    login.recovery_email = Some(format!("{NEEDLE_LOGIN_RECOVERY_EMAIL}@example.test"));
    login.recovery_phone = Some(NEEDLE_LOGIN_RECOVERY_PHONE.to_string());
    login.notes = Some(NEEDLE_LOGIN_NOTES.to_string());
    login.import_source = Some(NEEDLE_LOGIN_IMPORT_SOURCE.to_string());
    login.legacy_fields = vec![legacy_field(NEEDLE_LOGIN_LEGACY_FIELD)];
    login.tags = vec!["daily".to_string()];
    login.folder_id = Some("folder-travel".to_string());
    login.favourite = true;
    login.last_used_at = Some(1_700_000_100);
    payload.entries.push(login);

    let mut identity = Identity::default();
    identity.id = ALL_KINDS_IDENTITY_ID.to_string();
    identity.revision = 1;
    identity.label = "Passport Profile".to_string();
    identity.full_name = "Marlow Fennick".to_string();
    identity.email = "marlow@mailbox.example.test".to_string();
    identity.phone = "+370 600 00000".to_string();
    identity.address_line1 = NEEDLE_IDENTITY_ADDRESS_LINE1.to_string();
    identity.address_line2 = NEEDLE_IDENTITY_ADDRESS_LINE2.to_string();
    identity.city = "Kaunas".to_string();
    identity.region = NEEDLE_IDENTITY_REGION.to_string();
    identity.postal_code = NEEDLE_IDENTITY_POSTAL_CODE.to_string();
    identity.country = "Lithuania".to_string();
    identity.legacy_fields = vec![legacy_field(NEEDLE_IDENTITY_LEGACY_FIELD)];
    identity.last_used_at = Some(1_700_000_200);
    payload.identities.push(identity);

    let mut note = SecureNote::default();
    note.id = ALL_KINDS_SECURE_NOTE_ID.to_string();
    note.revision = 1;
    note.title = "Garden Plans".to_string();
    note.content = NEEDLE_SECURE_NOTE_CONTENT.to_string();
    note.legacy_fields = vec![legacy_field(NEEDLE_SECURE_NOTE_LEGACY_FIELD)];
    payload.secure_notes.push(note);

    let mut locked_note = SecureNote::default();
    locked_note.id = ALL_KINDS_LOCKED_SECURE_NOTE_ID.to_string();
    locked_note.revision = 1;
    locked_note.title = "Cellar Inventory".to_string();
    locked_note.content = NEEDLE_LOCKED_SECURE_NOTE_CONTENT.to_string();
    locked_note.locked = true;
    payload.secure_notes.push(locked_note);

    let mut card = Card::default();
    card.id = ALL_KINDS_CARD_ID.to_string();
    card.revision = 1;
    card.title = "Travel Card".to_string();
    card.cardholder_name = "Marlow Fennick".to_string();
    card.number = NEEDLE_CARD_NUMBER.to_string();
    card.expiry_month = NEEDLE_CARD_EXPIRY_MONTH.to_string();
    card.expiry_year = NEEDLE_CARD_EXPIRY_YEAR.to_string();
    card.security_code = NEEDLE_CARD_SECURITY_CODE.to_string();
    card.brand = "Fictional Visa".to_string();
    card.notes = NEEDLE_CARD_NOTES.to_string();
    card.legacy_fields = vec![legacy_field(NEEDLE_CARD_LEGACY_FIELD)];
    payload.cards.push(card);

    let mut wifi = WifiNetwork::default();
    wifi.id = ALL_KINDS_WIFI_ID.to_string();
    wifi.revision = 1;
    wifi.title = "Home Router".to_string();
    wifi.ssid = "LanternNet".to_string();
    wifi.password = NEEDLE_WIFI_PASSWORD.to_string();
    wifi.security_type = NEEDLE_WIFI_SECURITY_TYPE.to_string();
    wifi.notes = NEEDLE_WIFI_NOTES.to_string();
    payload.wifi_networks.push(wifi);

    let mut ssh = SshKey::default();
    ssh.id = ALL_KINDS_SSH_KEY_ID.to_string();
    ssh.revision = 1;
    ssh.title = "Build Server".to_string();
    ssh.key_type = "ed25519".to_string();
    ssh.private_key = NEEDLE_SSH_PRIVATE_KEY.to_string();
    ssh.public_key = NEEDLE_SSH_PUBLIC_KEY.to_string();
    ssh.passphrase = NEEDLE_SSH_PASSPHRASE.to_string();
    ssh.notes = NEEDLE_SSH_NOTES.to_string();
    payload.ssh_keys.push(ssh);

    let mut license = SoftwareLicense::default();
    license.id = ALL_KINDS_LICENSE_ID.to_string();
    license.revision = 1;
    license.title = "Editor Licence".to_string();
    license.product_name = "Quillwork Studio".to_string();
    license.purchased_from = "Brightmarket".to_string();
    license.license_key = NEEDLE_LICENSE_KEY.to_string();
    license.purchase_date = NEEDLE_LICENSE_PURCHASE_DATE.to_string();
    license.notes = NEEDLE_LICENSE_NOTES.to_string();
    payload.software_licenses.push(license);

    let mut document = DocumentMetadata::default();
    document.id = ALL_KINDS_DOCUMENT_ID.to_string();
    document.revision = 1;
    document.title = "Residence Permit".to_string();
    document.document_type = "Residence card".to_string();
    document.document_number = NEEDLE_DOCUMENT_NUMBER.to_string();
    document.issuing_authority = "Fictional Migration Office".to_string();
    document.issue_date = NEEDLE_DOCUMENT_ISSUE_DATE.to_string();
    document.expiry_date = NEEDLE_DOCUMENT_EXPIRY_DATE.to_string();
    document.notes = NEEDLE_DOCUMENT_NOTES.to_string();
    document.attachments = vec![Attachment {
        id: "attachment-1".to_string(),
        filename: format!("{NEEDLE_DOCUMENT_ATTACHMENT_NAME}.pdf"),
        content_type: "application/pdf".to_string(),
        size: 4,
        data: vec![1, 2, 3, 4],
    }];
    payload.documents.push(document);

    let mut record = CustomRecord::default();
    record.id = ALL_KINDS_CUSTOM_RECORD_ID.to_string();
    record.revision = 1;
    record.title = "Locker Combination".to_string();
    record.fields = vec![
        CustomFieldEntry {
            label: "Locker row".to_string(),
            value: NEEDLE_CUSTOM_FIELD_VALUE.to_string(),
            kind: NEEDLE_CUSTOM_FIELD_KIND.to_string(),
        },
        CustomFieldEntry {
            label: "Spare code".to_string(),
            value: NEEDLE_CUSTOM_SECRET_FIELD_VALUE.to_string(),
            kind: "secret".to_string(),
        },
    ];
    record.notes = NEEDLE_CUSTOM_NOTES.to_string();
    payload.custom_records.push(record);
}

pub const NEEDLE_LOGIN_TOTP_SEED: &str = "needleseedloginsecretabc";
pub const NEEDLE_SECOND_TOTP_SEED: &str = "needleseedsecondlogindef";
pub const NEEDLE_UNUSABLE_TOTP_SEED: &str = "needleseedunusable!";
pub const NEEDLE_SECOND_BACKUP_CODE: &str = "needleloginbackupcodetwo";
pub const NEEDLE_ATTACHMENT_BYTES: &str = "needleattachmentbytes";
pub const NEEDLE_TRASHED_PASSWORD: &str = "needletrashedpassword";

pub const DETAIL_PLAIN_LOGIN_ID: &str = "detail-plain-login";
pub const DETAIL_SECOND_TOTP_LOGIN_ID: &str = "detail-second-totp-login";
pub const DETAIL_UNUSABLE_TOTP_LOGIN_ID: &str = "detail-unusable-totp-login";
pub const DETAIL_GAP_CARD_ID: &str = "detail-gap-card";
pub const DETAIL_TRASHED_LOGIN_ID: &str = "detail-trashed-login";

pub const SLOT_NEEDLES: [&str; 20] = [
    NEEDLE_LOGIN_PASSWORD,
    NEEDLE_LOGIN_BACKUP_CODE,
    NEEDLE_SECOND_BACKUP_CODE,
    NEEDLE_LOGIN_LEGACY_FIELD,
    NEEDLE_LOGIN_TOTP_SEED,
    NEEDLE_SECOND_TOTP_SEED,
    NEEDLE_UNUSABLE_TOTP_SEED,
    NEEDLE_IDENTITY_LEGACY_FIELD,
    NEEDLE_SECURE_NOTE_LEGACY_FIELD,
    NEEDLE_LOCKED_SECURE_NOTE_CONTENT,
    NEEDLE_CARD_NUMBER,
    NEEDLE_CARD_SECURITY_CODE,
    NEEDLE_CARD_LEGACY_FIELD,
    NEEDLE_WIFI_PASSWORD,
    NEEDLE_SSH_PRIVATE_KEY,
    NEEDLE_SSH_PASSPHRASE,
    NEEDLE_LICENSE_KEY,
    NEEDLE_DOCUMENT_NUMBER,
    NEEDLE_CUSTOM_SECRET_FIELD_VALUE,
    NEEDLE_ATTACHMENT_BYTES,
];

pub fn add_detail_extras(payload: &mut VaultPayload) {
    add_all_kinds(payload);

    if let Some(login) = payload
        .entries
        .iter_mut()
        .find(|entry| entry.id == ALL_KINDS_LOGIN_ID)
    {
        login.totp = Some(NEEDLE_LOGIN_TOTP_SEED.to_string());
        login
            .backup_codes
            .push(NEEDLE_SECOND_BACKUP_CODE.to_string());
    }
    if let Some(attachment) = payload
        .documents
        .iter_mut()
        .find(|document| document.id == ALL_KINDS_DOCUMENT_ID)
        .and_then(|document| document.attachments.first_mut())
    {
        attachment.data = NEEDLE_ATTACHMENT_BYTES.as_bytes().to_vec();
        attachment.size = attachment.data.len() as u64;
    }

    let mut plain = VaultEntry::default();
    plain.id = DETAIL_PLAIN_LOGIN_ID.to_string();
    plain.revision = 1;
    plain.title = "Plain Forum".to_string();
    plain.username = "plain.otter".to_string();
    plain.url = "https://forum.example.test".to_string();
    payload.entries.push(plain);

    let mut second = VaultEntry::default();
    second.id = DETAIL_SECOND_TOTP_LOGIN_ID.to_string();
    second.revision = 1;
    second.title = "Anchor Bank".to_string();
    second.username = "anchor.otter".to_string();
    second.url = "https://bank.example.test".to_string();
    second.password = "Fictional-Pass-Bank".to_string();
    second.totp = Some(NEEDLE_SECOND_TOTP_SEED.to_string());
    payload.entries.push(second);

    let mut unusable = VaultEntry::default();
    unusable.id = DETAIL_UNUSABLE_TOTP_LOGIN_ID.to_string();
    unusable.revision = 1;
    unusable.title = "Broken Seed".to_string();
    unusable.username = "broken.otter".to_string();
    unusable.password = "Fictional-Pass-Broken".to_string();
    unusable.totp = Some(NEEDLE_UNUSABLE_TOTP_SEED.to_string());
    payload.entries.push(unusable);

    let mut gap = Card::default();
    gap.id = DETAIL_GAP_CARD_ID.to_string();
    gap.revision = 1;
    gap.title = "Gap Card".to_string();
    gap.number = "4000000000000002".to_string();
    payload.cards.push(gap);

    let mut trashed = VaultEntry::default();
    trashed.id = DETAIL_TRASHED_LOGIN_ID.to_string();
    trashed.revision = 1;
    trashed.title = "Deleted Login".to_string();
    trashed.username = "deleted.otter".to_string();
    trashed.password = NEEDLE_TRASHED_PASSWORD.to_string();
    sesame_core::trash::trash_item(payload, sesame_core::types::TaggedItem::Login(trashed));
}

pub fn build_details_vault(path: &Path) -> Result<(), String> {
    build_vault(path, add_detail_extras)
}

const MIXED_FIRST_WORDS: [&str; 24] = [
    "Harbor",
    "Lantern",
    "Quillwork",
    "Meadow",
    "Copper",
    "Juniper",
    "Maple",
    "Northwind",
    "Orchard",
    "Pebble",
    "Ridge",
    "Saffron",
    "Timber",
    "Willow",
    "Alder",
    "Birch",
    "Cobalt",
    "Dune",
    "Ember",
    "Fjord",
    "Glacier",
    "Hazel",
    "Indigo",
    "Kestrel",
];

const MIXED_SECOND_WORDS: [&str; 16] = [
    "Mail", "Bank", "Cloud", "Shop", "Travel", "Studio", "Router", "Server", "Permit", "Locker",
    "Forum", "Archive", "Gateway", "Console", "Portal", "Ledger",
];

const MIXED_FOLDERS: [&str; 6] = [
    "Personal",
    "Household",
    "Work Projects",
    "Travel Desk",
    "Family",
    "Archive",
];

const MIXED_TAGS: [&str; 6] = ["daily", "shared", "finance", "hardware", "legacy", "review"];

fn mixed_title(position: usize) -> String {
    let first = MIXED_FIRST_WORDS[position % MIXED_FIRST_WORDS.len()];
    let second = MIXED_SECOND_WORDS[(position / 3) % MIXED_SECOND_WORDS.len()];
    format!("{first} {second} {position:04}")
}

pub fn add_mixed_items(payload: &mut VaultPayload, count: usize) {
    payload.folders = MIXED_FOLDERS
        .iter()
        .enumerate()
        .map(|(index, name)| Folder {
            id: format!("folder-{index}"),
            name: (*name).to_string(),
        })
        .collect();
    for position in 1..=count {
        let id = format!("mixed-{position:05}");
        let title = mixed_title(position);
        let folder_id = (position % 7 != 0).then(|| format!("folder-{}", position % 6));
        let tags = if position % 4 == 0 {
            vec![MIXED_TAGS[position % MIXED_TAGS.len()].to_string()]
        } else {
            Vec::new()
        };
        let favourite = position % 25 == 0;
        let last_used_at = (position % 5 == 0).then(|| 1_700_000_000 + position as u64);
        match position % 9 {
            0 => {
                let mut item = VaultEntry::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.username = format!("user{position:05}");
                item.email = format!("user{position:05}@mailbox.example.test");
                item.url = format!("https://service{position:05}.example.test/login");
                item.password = format!("Fictional-Pass-{position:05}");
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.entries.push(item);
            }
            1 => {
                let mut item = Identity::default();
                item.id = id;
                item.revision = 1;
                item.label = title;
                item.full_name = format!("Marlow Fennick {position}");
                item.email = format!("marlow{position}@mailbox.example.test");
                item.phone = format!("+370 600 {position:05}");
                item.city = "Kaunas".to_string();
                item.country = "Lithuania".to_string();
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.identities.push(item);
            }
            2 => {
                let mut item = SecureNote::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.content = format!("Fictional note body {position}");
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.secure_notes.push(item);
            }
            3 => {
                let mut item = Card::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.cardholder_name = "Marlow Fennick".to_string();
                item.number = format!("4000{position:012}");
                item.security_code = "123".to_string();
                item.brand = "Fictional Visa".to_string();
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.cards.push(item);
            }
            4 => {
                let mut item = WifiNetwork::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.ssid = format!("LanternNet{position}");
                item.password = format!("fictional-wifi-{position}");
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.wifi_networks.push(item);
            }
            5 => {
                let mut item = SshKey::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.key_type = "ed25519".to_string();
                item.private_key = format!("fictional-private-key-{position}");
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.ssh_keys.push(item);
            }
            6 => {
                let mut item = SoftwareLicense::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.product_name = format!("Quillwork Studio {position}");
                item.purchased_from = "Brightmarket".to_string();
                item.license_key = format!("FICT-{position:05}-KEY");
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.software_licenses.push(item);
            }
            7 => {
                let mut item = DocumentMetadata::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.document_type = "Residence card".to_string();
                item.document_number = format!("FICT{position:07}");
                item.issuing_authority = "Fictional Migration Office".to_string();
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.documents.push(item);
            }
            _ => {
                let mut item = CustomRecord::default();
                item.id = id;
                item.revision = 1;
                item.title = title;
                item.fields = vec![
                    CustomFieldEntry {
                        label: "Locker row".to_string(),
                        value: format!("fictional-value-{position}"),
                        kind: String::new(),
                    },
                    CustomFieldEntry {
                        label: "Spare code".to_string(),
                        value: format!("fictional-spare-{position}"),
                        kind: "secret".to_string(),
                    },
                ];
                item.tags = tags;
                item.folder_id = folder_id;
                item.favourite = favourite;
                item.last_used_at = last_used_at;
                payload.custom_records.push(item);
            }
        }
    }
}
