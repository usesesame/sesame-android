use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use sesame_core::loader::{Credential, VaultLoader};
use sesame_mobile::{MobileError, VaultSession};

const MASTER_PASSWORD: &str = "fictional master password 01";
const WRONG_PASSWORD: &[u8] = b"fictional wrong password";
const PINNED_MTIME_SECONDS: u64 = 1_700_000_000;

struct Fixture {
    tag: &'static str,
    file_name: &'static str,
}

const FIXTURES: [Fixture; 5] = [
    Fixture {
        tag: "v0.1.0",
        file_name: "v0.1.0.sesame",
    },
    Fixture {
        tag: "v0.1.1",
        file_name: "v0.1.1.sesame",
    },
    Fixture {
        tag: "v0.2.0",
        file_name: "v0.2.0.sesame",
    },
    Fixture {
        tag: "v0.2.1",
        file_name: "v0.2.1.sesame",
    },
    Fixture {
        tag: "v0.2.2",
        file_name: "v0.2.2.sesame",
    },
];

const EXPECTED_LOGINS: [(&str, &str); 2] = [
    ("Empty optionals", ""),
    ("Kaffeehaus Müllerstraße", "frida@example.test"),
];

fn corpus_dir() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/compatibility")
}

fn fixture_bytes(fixture: &Fixture) -> Vec<u8> {
    fs::read(corpus_dir().join(fixture.file_name)).expect("fixture bytes")
}

struct Directory(PathBuf);

static DIRECTORY_COUNTER: AtomicU64 = AtomicU64::new(0);

impl Directory {
    fn new(label: &str) -> Self {
        let path = std::env::temp_dir().join(format!(
            "sesame-mobile-older-{label}-{}-{}-{}",
            std::process::id(),
            DIRECTORY_COUNTER.fetch_add(1, Ordering::SeqCst),
            SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .map_or(0, |elapsed| elapsed.as_nanos())
        ));
        fs::create_dir_all(&path).expect("test directory");
        Self(path)
    }

    fn place(&self, name: &str, bytes: &[u8]) -> String {
        let path = self.0.join(name);
        fs::write(&path, bytes).expect("vault copy");
        let file = fs::OpenOptions::new()
            .write(true)
            .open(&path)
            .expect("open vault copy");
        file.set_modified(UNIX_EPOCH + Duration::from_secs(PINNED_MTIME_SECONDS))
            .expect("pin modification time");
        path.to_string_lossy().into_owned()
    }
}

impl Drop for Directory {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[derive(Debug, PartialEq, Eq)]
struct FileState {
    bytes: Vec<u8>,
    length: u64,
    modified: SystemTime,
}

#[derive(Debug, PartialEq, Eq)]
struct DirectoryState {
    modified: SystemTime,
    files: BTreeMap<String, FileState>,
}

fn snapshot(directory: &Directory) -> DirectoryState {
    let modified = fs::metadata(&directory.0)
        .and_then(|meta| meta.modified())
        .expect("directory modification time");
    let mut files = BTreeMap::new();
    let mut pending = vec![directory.0.clone()];
    while let Some(folder) = pending.pop() {
        for entry in fs::read_dir(&folder).expect("directory listing") {
            let entry = entry.expect("directory entry");
            let meta = entry.metadata().expect("entry metadata");
            let name = entry
                .path()
                .strip_prefix(&directory.0)
                .expect("inside the directory")
                .to_string_lossy()
                .into_owned();
            if meta.is_dir() {
                pending.push(entry.path());
                continue;
            }
            assert!(meta.is_file(), "unexpected non-file entry");
            files.insert(
                name,
                FileState {
                    bytes: fs::read(entry.path()).expect("entry bytes"),
                    length: meta.len(),
                    modified: meta.modified().expect("entry modification time"),
                },
            );
        }
    }
    DirectoryState { modified, files }
}

fn describe(duration: Duration) -> String {
    format!("{:.1} ms", duration.as_secs_f64() * 1000.0)
}

#[test]
fn every_older_vault_unlocks_lists_its_logins_and_upgrades_once_with_a_byte_identical_copy() {
    for fixture in &FIXTURES {
        let bytes = fixture_bytes(fixture);
        let directory = Directory::new(fixture.tag);
        let path = directory.place("vault.sesame", &bytes);
        let before = snapshot(&directory);
        assert_eq!(before.files.len(), 1);
        assert_eq!(before.files["vault.sesame"].bytes, bytes);
        assert_eq!(before.files["vault.sesame"].length, bytes.len() as u64);
        assert_eq!(
            before.files["vault.sesame"].modified,
            UNIX_EPOCH + Duration::from_secs(PINNED_MTIME_SECONDS)
        );

        let started = Instant::now();
        let session = VaultSession::unlock(path, MASTER_PASSWORD.as_bytes().to_vec())
            .unwrap_or_else(|error| panic!("{} did not unlock: {error:?}", fixture.tag));
        let unlock_time = started.elapsed();
        println!("{} unlock took {}", fixture.tag, describe(unlock_time));

        assert!(!session.is_locked());
        assert_eq!(
            session.vault_name().expect("vault name"),
            "Fictional Story Vault",
            "{}",
            fixture.tag
        );
        let logins = session.logins().expect("logins");
        let listed: Vec<(&str, &str)> = logins
            .iter()
            .map(|login| (login.title.as_str(), login.username.as_str()))
            .collect();
        assert_eq!(listed, EXPECTED_LOGINS, "{}", fixture.tag);

        let upgraded = snapshot(&directory);
        let names: Vec<&String> = upgraded.files.keys().collect();
        assert_eq!(names.len(), 3, "{} wrote {names:?}", fixture.tag);
        let copy = names
            .iter()
            .find(|name| name.starts_with("backups/sesame-before-upgrade-"))
            .unwrap_or_else(|| panic!("{} kept no upgrade copy", fixture.tag));
        assert_eq!(upgraded.files[*copy].bytes, bytes, "{}", fixture.tag);
        assert_eq!(
            upgraded.files["vault.sesame.prev"].bytes, bytes,
            "{}",
            fixture.tag
        );
        let rewritten = &upgraded.files["vault.sesame"].bytes;
        assert_eq!(
            VaultLoader::probe_format(rewritten).expect("format"),
            11,
            "{}",
            fixture.tag
        );
        assert!(
            !VaultLoader::load(rewritten, Credential::MasterPassword(MASTER_PASSWORD))
                .expect("the upgraded vault opens")
                .migrated,
            "{} still needs a migration after its upgrade",
            fixture.tag
        );
        let before = upgraded;

        session.lock();
        assert!(session.is_locked());
        assert!(matches!(session.logins(), Err(MobileError::Locked)));
        drop(session);

        assert_eq!(
            snapshot(&directory),
            before,
            "{} changed the directory after lock",
            fixture.tag
        );
    }
}

#[test]
fn sesame_core_would_migrate_these_files_so_the_no_write_check_is_meaningful() {
    for fixture in &FIXTURES {
        let opened = VaultLoader::load(
            &fixture_bytes(fixture),
            Credential::MasterPassword(MASTER_PASSWORD),
        )
        .unwrap_or_else(|error| panic!("{} did not load: {error:?}", fixture.tag));
        assert!(
            opened.migration.payload_changed,
            "{} no longer needs a payload migration",
            fixture.tag
        );
    }
}

#[test]
fn a_wrong_password_fails_every_older_vault_without_writing() {
    for fixture in &FIXTURES {
        let directory = Directory::new(fixture.tag);
        let path = directory.place("vault.sesame", &fixture_bytes(fixture));
        let before = snapshot(&directory);

        let started = Instant::now();
        let result = VaultSession::unlock(path, WRONG_PASSWORD.to_vec());
        println!(
            "{} wrong password took {}",
            fixture.tag,
            describe(started.elapsed())
        );

        assert!(
            matches!(result, Err(MobileError::UnlockFailed)),
            "{} did not report UnlockFailed",
            fixture.tag
        );
        assert_eq!(snapshot(&directory), before, "{}", fixture.tag);
    }
}

#[test]
fn a_vault_truncated_by_one_byte_fails_without_writing() {
    for fixture in &FIXTURES {
        let bytes = fixture_bytes(fixture);
        let directory = Directory::new(fixture.tag);
        let path = directory.place("vault.sesame", &bytes[..bytes.len() - 1]);
        let before = snapshot(&directory);

        let result = VaultSession::unlock(path, MASTER_PASSWORD.as_bytes().to_vec());

        assert!(
            matches!(result, Err(MobileError::VaultDamaged)),
            "{} truncated by one byte did not report VaultDamaged",
            fixture.tag
        );
        assert_eq!(snapshot(&directory), before, "{}", fixture.tag);
    }
}
