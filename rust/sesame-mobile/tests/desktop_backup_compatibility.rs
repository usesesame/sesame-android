use std::collections::HashSet;
use std::env;
use std::fs;
use std::path::{Path, PathBuf};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_mobile::{
    core_api_version, create_vault, import_pc_vault, import_vault, ItemKind, MobileError,
    ReplaceCase, VaultSession,
};

const PASSWORD: &str = "fictional-otter-meadow-42";
const EXPECTED_SCHEMA: &str = "sesame.pc-link.expected/1";
const CURRENT_ARTIFACT: &str = "desktop-0.6.0.sesame";
const CURRENT_EXPECTED: &str = "desktop-0.6.0.expected.json";
const OLDER_ARTIFACT: &str = "desktop-format-10.sesame";
const OLDER_EXPECTED: &str = "desktop-format-10.expected.json";
const CURRENT_FORMAT: u8 = 11;

fn fixture(name: &str) -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("tests")
        .join("fixtures")
        .join(name)
}

struct Counts {
    attachments: usize,
    cards: usize,
    custom_records: usize,
    documents: usize,
    favourites: usize,
    folders: usize,
    identities: usize,
    logins: usize,
    secure_notes: usize,
    software_licenses: usize,
    ssh_keys: usize,
    tagged_items: usize,
    total_items: usize,
    wifi_networks: usize,
}

struct Kdf {
    algorithm: String,
    iterations: u32,
    memory_kib: u32,
    parallelism: u32,
}

struct Expected {
    artifact: String,
    artifact_bytes: usize,
    artifact_sha256: String,
    compatibility: String,
    core_api_version: u32,
    counts: Counts,
    format_version: u8,
    hello_wrap: bool,
    kdf: Kdf,
    pin_wrap: bool,
    recovery_wrap: bool,
    revision: u64,
    setup_complete: bool,
    source_sha256: String,
    vault_id: String,
}

fn field<'a>(text: &'a str, key: &str) -> &'a str {
    let marker = format!("\"{key}\":");
    let start = text
        .find(&marker)
        .unwrap_or_else(|| panic!("missing {key}"))
        + marker.len();
    let rest = text[start..].trim_start();
    let end = rest.find([',', '\n', '}']).unwrap_or(rest.len());
    rest[..end].trim()
}

fn text_value(text: &str, key: &str) -> String {
    let value = field(text, key);
    value
        .strip_prefix('"')
        .and_then(|inner| inner.strip_suffix('"'))
        .unwrap_or_else(|| panic!("{key} is not a string"))
        .to_string()
}

fn number_value<T: std::str::FromStr>(text: &str, key: &str) -> T {
    field(text, key)
        .parse()
        .unwrap_or_else(|_| panic!("{key} is not a number"))
}

fn bool_value(text: &str, key: &str) -> bool {
    match field(text, key) {
        "true" => true,
        "false" => false,
        _ => panic!("{key} is not a boolean"),
    }
}

impl Expected {
    fn parse(text: &str) -> Self {
        assert_eq!(text_value(text, "schema"), EXPECTED_SCHEMA);
        Self {
            artifact: text_value(text, "artifact"),
            artifact_bytes: number_value(text, "artifactBytes"),
            artifact_sha256: text_value(text, "artifactSha256"),
            compatibility: text_value(text, "compatibility"),
            core_api_version: number_value(text, "coreApiVersion"),
            counts: Counts {
                attachments: number_value(text, "attachments"),
                cards: number_value(text, "cards"),
                custom_records: number_value(text, "customRecords"),
                documents: number_value(text, "documents"),
                favourites: number_value(text, "favourites"),
                folders: number_value(text, "folders"),
                identities: number_value(text, "identities"),
                logins: number_value(text, "logins"),
                secure_notes: number_value(text, "secureNotes"),
                software_licenses: number_value(text, "softwareLicenses"),
                ssh_keys: number_value(text, "sshKeys"),
                tagged_items: number_value(text, "taggedItems"),
                total_items: number_value(text, "totalItems"),
                wifi_networks: number_value(text, "wifiNetworks"),
            },
            format_version: number_value(text, "formatVersion"),
            hello_wrap: bool_value(text, "helloWrap"),
            kdf: Kdf {
                algorithm: text_value(text, "algorithm"),
                iterations: number_value(text, "iterations"),
                memory_kib: number_value(text, "memoryKiB"),
                parallelism: number_value(text, "parallelism"),
            },
            pin_wrap: bool_value(text, "pinWrap"),
            recovery_wrap: bool_value(text, "recoveryWrap"),
            revision: number_value(text, "revision"),
            setup_complete: bool_value(text, "setupComplete"),
            source_sha256: text_value(text, "sourceSha256"),
            vault_id: text_value(text, "vaultId"),
        }
    }
}

struct Directory(PathBuf);

impl Directory {
    fn new() -> Self {
        let path = env::temp_dir().join(format!(
            "sesame-desktop-compatibility-{}-{}",
            std::process::id(),
            sesame_core::random_id()
        ));
        fs::create_dir_all(&path).expect("test directory");
        Self(path)
    }

    fn vault(&self) -> PathBuf {
        self.0.join("vault.sesame")
    }

    fn baseline(&self) -> PathBuf {
        self.0.join("vault.baseline")
    }

    fn staging_count(&self) -> usize {
        fs::read_dir(self.0.join("restore-staging"))
            .map(|entries| entries.count())
            .unwrap_or(0)
    }
}

impl Drop for Directory {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn read_baseline(path: &Path) -> (String, u64, u64) {
    let text = fs::read_to_string(path).expect("baseline");
    let mut lines = text.lines();
    let vault_id = lines.next().expect("baseline id").to_string();
    let revision = lines
        .next()
        .expect("baseline revision")
        .parse()
        .expect("revision");
    let set_at = lines.next().expect("baseline time").parse().expect("time");
    assert!(lines.next().is_none());
    (vault_id, revision, set_at)
}

fn item_count(session: &VaultSession, kind: ItemKind) -> usize {
    session.items(Some(kind)).expect("items").len()
}

fn assert_records(session: &VaultSession, expected: &Expected) {
    let items = session.items(None).expect("items");
    assert_eq!(items.len(), expected.counts.total_items);
    assert_eq!(items.len(), expected.counts.tagged_items);
    let ids: HashSet<&str> = items.iter().map(|item| item.id.as_str()).collect();
    assert_eq!(ids.len(), items.len());
    assert_eq!(
        session.logins().expect("logins").len(),
        expected.counts.logins
    );
    assert_eq!(item_count(session, ItemKind::Login), expected.counts.logins);
    assert_eq!(
        item_count(session, ItemKind::Identity),
        expected.counts.identities
    );
    assert_eq!(
        item_count(session, ItemKind::SecureNote),
        expected.counts.secure_notes
    );
    assert_eq!(item_count(session, ItemKind::Card), expected.counts.cards);
    assert_eq!(
        item_count(session, ItemKind::WifiNetwork),
        expected.counts.wifi_networks
    );
    assert_eq!(
        item_count(session, ItemKind::SshKey),
        expected.counts.ssh_keys
    );
    assert_eq!(
        item_count(session, ItemKind::SoftwareLicense),
        expected.counts.software_licenses
    );
    assert_eq!(
        item_count(session, ItemKind::Document),
        expected.counts.documents
    );
    assert_eq!(
        item_count(session, ItemKind::CustomRecord),
        expected.counts.custom_records
    );
    assert_eq!(
        session.folders().expect("folders").len(),
        expected.counts.folders
    );
    assert_eq!(
        session.home().expect("home").favourites.len(),
        expected.counts.favourites
    );
    let attachments: usize = session
        .items(Some(ItemKind::Document))
        .expect("documents")
        .iter()
        .map(|document| {
            session
                .document_attachments(document.id.clone())
                .expect("attachments")
                .len()
        })
        .sum();
    assert_eq!(attachments, expected.counts.attachments);
}

fn assert_baseline(directory: &Directory, expected: &Expected) {
    let (vault_id, revision, set_at) = read_baseline(&directory.baseline());
    assert_eq!(vault_id, expected.vault_id);
    assert_eq!(revision, expected.revision);
    assert!(set_at > 0);
}

fn assert_artifact_metadata(source: &[u8], expected: &Expected) {
    let opened = VaultLoader::load(source, Credential::MasterPassword(PASSWORD))
        .expect("artifact authenticates");
    assert_eq!(opened.file.format_version, expected.format_version);
    assert_eq!(opened.file.kdf.algorithm, expected.kdf.algorithm);
    assert_eq!(opened.file.kdf.iterations, expected.kdf.iterations);
    assert_eq!(opened.file.kdf.memory_kib, expected.kdf.memory_kib);
    assert_eq!(opened.file.kdf.parallelism, expected.kdf.parallelism);
    assert_eq!(opened.file.pin_wrap.is_some(), expected.pin_wrap);
    assert_eq!(opened.file.hello_wrap.is_some(), expected.hello_wrap);
    assert_eq!(opened.file.recovery_wrap.is_some(), expected.recovery_wrap);
    assert_eq!(opened.file.setup_complete, expected.setup_complete);
    assert_eq!(
        opened.payload.vault_id.as_deref(),
        Some(expected.vault_id.as_str())
    );
    assert_eq!(opened.payload.revision, expected.revision);
}

#[test]
fn a_current_desktop_backup_imports_inspects_and_replaces_with_its_baseline() {
    let artifact_path = fixture(CURRENT_ARTIFACT);
    let expected_path = fixture(CURRENT_EXPECTED);
    let source = fs::read(&artifact_path).expect("artifact");
    let expected = Expected::parse(&fs::read_to_string(&expected_path).expect("expected"));

    assert_eq!(expected.artifact, CURRENT_ARTIFACT);
    assert_eq!(expected.compatibility, "current");
    assert_eq!(expected.core_api_version, core_api_version());
    assert_eq!(expected.artifact_bytes, source.len());
    assert_eq!(expected.source_sha256, expected.artifact_sha256);

    let directory = Directory::new();
    let vault_path = directory.vault();
    let imported = import_vault(
        source.clone(),
        PASSWORD.as_bytes().to_vec(),
        vault_path.to_string_lossy().into_owned(),
    )
    .expect("import");
    assert_eq!(imported.login_count, expected.counts.logins as u64);
    assert_eq!(fs::read(&vault_path).expect("vault"), source);
    assert_baseline(&directory, &expected);
    assert_artifact_metadata(&source, &expected);

    let session = VaultSession::unlock(
        vault_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlock");
    assert!(!session.is_locked());
    assert!(session.setup_complete().expect("setup"));
    assert!(!session.vault_name().expect("name").is_empty());
    let status = session.backup_status().expect("status");
    assert!(status.baseline_known);
    assert!(!status.changed_on_phone);
    assert_eq!(status.revision, expected.revision);
    assert_eq!(status.item_count as usize, expected.counts.total_items);
    assert!(status.baseline_set_at.is_some());
    assert_records(&session, &expected);

    let inspection = session
        .inspect_backup(source.clone(), PASSWORD.as_bytes().to_vec())
        .expect("inspect");
    assert_eq!(inspection.case, ReplaceCase::SameVault);
    assert!(inspection.same_vault);
    assert!(!inspection.changed_on_phone);
    assert!(!inspection.backup_is_older);
    assert!(inspection.setup_complete);
    assert_eq!(inspection.backup_revision, expected.revision);
    assert_eq!(inspection.phone_revision, expected.revision);
    assert_eq!(inspection.item_count as usize, expected.counts.total_items);
    assert_eq!(inspection.login_count as usize, expected.counts.logins);
    assert!(!inspection.token.is_empty());
    assert_eq!(fs::read(&artifact_path).expect("artifact"), source);
    assert_eq!(fs::read(&vault_path).expect("vault"), source);

    let before_replace = fs::read(&vault_path).expect("vault");
    let outcome = session
        .replace_from_backup(inspection.token, inspection.case)
        .expect("replace");
    assert!(session.is_locked());
    let safety = directory.0.join("backups").join(&outcome.safety_copy);
    assert_eq!(fs::read(safety).expect("safety copy"), before_replace);
    assert_eq!(directory.staging_count(), 0);
    assert_eq!(fs::read(&artifact_path).expect("artifact"), source);

    let reopened = VaultSession::unlock(
        vault_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("reopen");
    let status = reopened.backup_status().expect("status");
    assert!(status.baseline_known);
    assert!(!status.changed_on_phone);
    assert_eq!(status.revision, expected.revision);
    assert_eq!(status.item_count as usize, expected.counts.total_items);
    assert_records(&reopened, &expected);
    assert_baseline(&directory, &expected);
    assert_eq!(fs::read(&artifact_path).expect("artifact"), source);
}

#[test]
fn the_current_desktop_backup_uses_its_expected_binding_through_the_pc_paths() {
    let artifact_path = fixture(CURRENT_ARTIFACT);
    let expected_path = fixture(CURRENT_EXPECTED);
    let source = fs::read(&artifact_path).expect("artifact");
    let expected = Expected::parse(&fs::read_to_string(&expected_path).expect("expected"));

    assert_eq!(expected.artifact, CURRENT_ARTIFACT);
    assert_eq!(expected.compatibility, "current");
    assert_eq!(expected.artifact_bytes, source.len());
    assert_eq!(expected.source_sha256, expected.artifact_sha256);

    let directory = Directory::new();
    let vault_path = directory.vault();
    let candidate_path = directory.0.join("candidate.sesame");
    fs::write(&candidate_path, &source).expect("candidate");
    let imported = import_pc_vault(
        source.clone(),
        PASSWORD.as_bytes().to_vec(),
        vault_path.to_string_lossy().into_owned(),
        expected.vault_id.clone(),
    )
    .expect("pc import");
    assert_eq!(imported.login_count, expected.counts.logins as u64);
    assert_eq!(fs::read(&vault_path).expect("vault"), source);
    assert_eq!(fs::read(&candidate_path).expect("candidate"), source);
    assert_baseline(&directory, &expected);
    assert_artifact_metadata(&source, &expected);

    let session = VaultSession::unlock(
        vault_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlock");
    let inspection = session
        .inspect_pc_backup(
            source.clone(),
            PASSWORD.as_bytes().to_vec(),
            expected.vault_id.clone(),
        )
        .expect("inspect");
    assert_eq!(inspection.case, ReplaceCase::SameVault);
    assert!(inspection.same_vault);
    assert!(!inspection.changed_on_phone);
    assert!(!inspection.backup_is_older);
    assert_eq!(inspection.backup_revision, expected.revision);
    assert_eq!(inspection.phone_revision, expected.revision);
    assert_eq!(inspection.item_count as usize, expected.counts.total_items);

    let vault_before = fs::read(&vault_path).expect("vault before");
    let baseline_before = fs::read(directory.baseline()).expect("baseline before");
    let mismatch = session.inspect_pc_backup(
        source.clone(),
        PASSWORD.as_bytes().to_vec(),
        "fictional-other-vault-id".to_string(),
    );
    assert!(matches!(mismatch, Err(MobileError::PcVaultMismatch)));
    let wrong_password = session.inspect_pc_backup(
        source.clone(),
        b"fictional wrong password".to_vec(),
        expected.vault_id.clone(),
    );
    assert!(matches!(
        wrong_password,
        Err(MobileError::BackupWrongSecret)
    ));
    assert_eq!(fs::read(&vault_path).expect("vault after"), vault_before);
    assert_eq!(
        fs::read(directory.baseline()).expect("baseline after"),
        baseline_before
    );
    assert_eq!(directory.staging_count(), 0);
    assert!(!directory.0.join("backups").exists());

    let first_id = session.items(None).expect("items")[0].id.clone();
    session.set_favourite(first_id, true).expect("phone change");
    let changed = fs::read(&vault_path).expect("changed");
    let changed_inspection = session
        .inspect_pc_backup(
            source.clone(),
            PASSWORD.as_bytes().to_vec(),
            expected.vault_id.clone(),
        )
        .expect("inspect changed");
    assert_eq!(
        changed_inspection.case,
        ReplaceCase::SameVaultChangedOnPhone
    );
    assert!(changed_inspection.same_vault);
    assert!(changed_inspection.changed_on_phone);
    assert!(changed_inspection.backup_is_older);
    assert!(changed_inspection.phone_revision > changed_inspection.backup_revision);
    assert_eq!(directory.staging_count(), 0);
    assert_eq!(fs::read(&vault_path).expect("vault changed"), changed);
    assert_eq!(
        fs::read(directory.baseline()).expect("baseline changed"),
        baseline_before
    );

    let outcome = session
        .replace_from_backup(changed_inspection.token, changed_inspection.case)
        .expect("replace");
    assert!(session.is_locked());
    assert_eq!(
        fs::read(directory.0.join("backups").join(&outcome.safety_copy)).expect("safety copy"),
        changed
    );
    let reopened = VaultSession::unlock(
        vault_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("reopen");
    assert_records(&reopened, &expected);
    assert_baseline(&directory, &expected);
    assert!(!reopened.backup_status().expect("status").changed_on_phone);
    assert_eq!(fs::read(&candidate_path).expect("candidate"), source);
    assert_eq!(fs::read(&artifact_path).expect("artifact"), source);

    let other = Directory::new();
    let other_path = other.vault();
    let created = create_vault(
        other_path.to_string_lossy().into_owned(),
        "Fictional local vault".to_string(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("local vault");
    let local_before = fs::read(&other_path).expect("local before");
    let different = created
        .session
        .inspect_pc_backup(
            source.clone(),
            PASSWORD.as_bytes().to_vec(),
            expected.vault_id.clone(),
        )
        .expect("inspect different vault");
    assert_eq!(different.case, ReplaceCase::DifferentVault);
    assert!(!different.same_vault);
    assert!(!different.changed_on_phone);
    assert_eq!(other.staging_count(), 0);
    let replacement = created
        .session
        .replace_from_backup(different.token, different.case)
        .expect("replace different vault");
    assert!(created.session.is_locked());
    assert_eq!(
        fs::read(other.0.join("backups").join(&replacement.safety_copy)).expect("safety copy"),
        local_before
    );
    let reopened_other = VaultSession::unlock(
        other_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("reopen other");
    assert_records(&reopened_other, &expected);
    assert_baseline(&other, &expected);
    assert_eq!(fs::read(&candidate_path).expect("candidate"), source);
    assert_eq!(fs::read(&artifact_path).expect("artifact"), source);
}

#[test]
fn an_older_desktop_backup_imports_unchanged_and_upgrades_when_first_unlocked() {
    let source = fs::read(fixture(OLDER_ARTIFACT)).expect("artifact");
    let expected = Expected::parse(&fs::read_to_string(fixture(OLDER_EXPECTED)).expect("expected"));
    assert_eq!(expected.artifact, OLDER_ARTIFACT);
    assert_eq!(expected.compatibility, "older");
    assert!(expected.format_version < CURRENT_FORMAT);
    assert_eq!(expected.artifact_bytes, source.len());
    assert_eq!(expected.source_sha256, expected.artifact_sha256);

    let directory = Directory::new();
    let vault_path = directory.vault();
    let imported = import_vault(
        source.clone(),
        PASSWORD.as_bytes().to_vec(),
        vault_path.to_string_lossy().into_owned(),
    )
    .expect("import");
    assert_eq!(imported.login_count, expected.counts.logins as u64);
    assert_eq!(fs::read(&vault_path).expect("vault"), source);
    assert_baseline(&directory, &expected);

    let session = VaultSession::unlock(
        vault_path.to_string_lossy().into_owned(),
        PASSWORD.as_bytes().to_vec(),
    )
    .expect("unlock");
    let upgraded = fs::read(&vault_path).expect("upgraded vault");
    assert_ne!(upgraded, source);
    let opened = VaultLoader::load(&upgraded, Credential::MasterPassword(PASSWORD))
        .expect("upgraded vault authenticates");
    assert_eq!(opened.file.format_version, CURRENT_FORMAT);
    assert_eq!(
        opened.payload.vault_id.as_deref(),
        Some(expected.vault_id.as_str())
    );
    assert_eq!(opened.payload.revision, expected.revision + 1);
    let status = session.backup_status().expect("status");
    assert_eq!(status.revision, expected.revision + 1);
    assert_eq!(status.item_count as usize, expected.counts.total_items);
    assert!(!status.changed_on_phone);
    assert_records(&session, &expected);
    assert_eq!(fs::read(fixture(OLDER_ARTIFACT)).expect("artifact"), source);
}
