use std::path::PathBuf;
use std::sync::OnceLock;
use std::time::Instant;

use sesame_core::loader::{Credential, VaultLoader};
use sesame_core::random_id;
use sesame_core::types::VaultPayload;

use crate::fixtures::{
    build_all_kinds_vault, build_details_vault, build_fixture_vault, FIXTURE_PASSWORD,
};
use crate::session::SessionCore;
use crate::target::FillTarget;

pub(crate) const FIXTURE_LOGINS: usize = 3;

pub(crate) struct TestDir(PathBuf);

impl TestDir {
    pub(crate) fn new() -> Self {
        let path = std::env::temp_dir().join(format!("sesame-mobile-test-{}", random_id()));
        std::fs::create_dir(&path).expect("test directory");
        Self(path)
    }

    pub(crate) fn root(&self) -> PathBuf {
        self.0.clone()
    }

    pub(crate) fn path(&self, name: &str) -> PathBuf {
        self.0.join(name)
    }

    pub(crate) fn file_count(&self) -> usize {
        std::fs::read_dir(&self.0)
            .expect("directory listing")
            .count()
    }
}

impl Drop for TestDir {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

pub(crate) fn fixture_bytes() -> &'static [u8] {
    static BYTES: OnceLock<Vec<u8>> = OnceLock::new();
    BYTES.get_or_init(|| {
        let directory = TestDir::new();
        let path = directory.path("fixture.sesame");
        build_fixture_vault(&path, FIXTURE_LOGINS).expect("fixture vault");
        std::fs::read(path).expect("fixture bytes")
    })
}

fn opened_fixture() -> &'static ([u8; 32], VaultPayload) {
    static OPENED: OnceLock<([u8; 32], VaultPayload)> = OnceLock::new();
    OPENED.get_or_init(|| {
        let opened = VaultLoader::load(
            fixture_bytes(),
            Credential::MasterPassword(FIXTURE_PASSWORD),
        )
        .expect("fixture opens");
        let mut key = [0u8; 32];
        key.copy_from_slice(&*opened.key);
        (key, opened.payload.clone())
    })
}

pub(crate) fn fixture_key() -> [u8; 32] {
    opened_fixture().0
}

pub(crate) fn fixture_payload() -> VaultPayload {
    opened_fixture().1.clone()
}

pub(crate) fn all_kinds_bytes() -> &'static [u8] {
    static BYTES: OnceLock<Vec<u8>> = OnceLock::new();
    BYTES.get_or_init(|| {
        let directory = TestDir::new();
        let path = directory.path("all-kinds.sesame");
        build_all_kinds_vault(&path).expect("all kinds vault");
        std::fs::read(path).expect("all kinds bytes")
    })
}

fn write_bytes(directory: &TestDir, bytes: &[u8]) -> String {
    let path = directory.path("vault.sesame");
    std::fs::write(&path, bytes).expect("fixture file");
    path.to_string_lossy().into_owned()
}

pub(crate) fn write_fixture(directory: &TestDir) -> String {
    write_bytes(directory, fixture_bytes())
}

pub(crate) fn write_all_kinds(directory: &TestDir) -> String {
    write_bytes(directory, all_kinds_bytes())
}

pub(crate) fn unlocked_all_kinds_core(directory: &TestDir) -> SessionCore {
    let path = write_all_kinds(directory);
    SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

pub(crate) fn unlocked_core(directory: &TestDir) -> SessionCore {
    let path = write_fixture(directory);
    SessionCore::open(&path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}

pub(crate) fn digest(seed: char) -> String {
    seed.to_string().repeat(64)
}

pub(crate) fn target(package: &str, digests: &[String]) -> FillTarget {
    FillTarget {
        package_name: package.to_string(),
        signing_cert_sha256: digests.to_vec(),
        web_origin: None,
    }
}

pub(crate) fn details_bytes() -> &'static [u8] {
    static BYTES: OnceLock<Vec<u8>> = OnceLock::new();
    BYTES.get_or_init(|| {
        let directory = TestDir::new();
        let path = directory.path("details.sesame");
        build_details_vault(&path).expect("details vault");
        std::fs::read(path).expect("details bytes")
    })
}

pub(crate) fn write_details(directory: &TestDir) -> String {
    write_bytes(directory, details_bytes())
}

pub(crate) fn unlocked_details_core(directory: &TestDir, now: Instant) -> SessionCore {
    let path = write_details(directory);
    SessionCore::open_at(now, &path, FIXTURE_PASSWORD.as_bytes()).expect("unlocked core")
}
