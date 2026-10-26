use std::alloc::{GlobalAlloc, Layout, System};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};

use sesame_mobile::fixtures::{build_fixture_vault, FIXTURE_PASSWORD};
use sesame_mobile::{import_vault, VaultSession};

const WRONG_PASSWORD: &[u8] = b"fictional-wrong-needle-passphrase-51";
const OVERSIZED_PASSWORD_UNIT: &[u8] = b"fictional-oversized-needle-passphrase-";
const MAX_SCANNED_BLOCK: usize = 1 << 20;

struct WatchingAllocator;

static WATCHING: AtomicBool = AtomicBool::new(false);
static SAW_UNWIPED_PASSWORD: AtomicBool = AtomicBool::new(false);

fn needles() -> [&'static [u8]; 3] {
    [
        FIXTURE_PASSWORD.as_bytes(),
        WRONG_PASSWORD,
        OVERSIZED_PASSWORD_UNIT,
    ]
}

unsafe impl GlobalAlloc for WatchingAllocator {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, pointer: *mut u8, layout: Layout) {
        if WATCHING.load(Ordering::SeqCst) && layout.size() <= MAX_SCANNED_BLOCK {
            let block = unsafe { std::slice::from_raw_parts(pointer, layout.size()) };
            for needle in needles() {
                if block.windows(needle.len()).any(|window| window == needle) {
                    SAW_UNWIPED_PASSWORD.store(true, Ordering::SeqCst);
                }
            }
        }
        unsafe { System.dealloc(pointer, layout) }
    }
}

#[global_allocator]
static ALLOCATOR: WatchingAllocator = WatchingAllocator;

struct Directory(PathBuf);

impl Drop for Directory {
    fn drop(&mut self) {
        let _ = std::fs::remove_dir_all(&self.0);
    }
}

fn watched<T>(operation: impl FnOnce() -> T) -> (T, bool) {
    SAW_UNWIPED_PASSWORD.store(false, Ordering::SeqCst);
    WATCHING.store(true, Ordering::SeqCst);
    let result = operation();
    WATCHING.store(false, Ordering::SeqCst);
    (result, SAW_UNWIPED_PASSWORD.load(Ordering::SeqCst))
}

fn oversized_password() -> Vec<u8> {
    OVERSIZED_PASSWORD_UNIT.repeat(120)
}

#[test]
fn no_freed_block_holds_a_password_after_unlock_or_import() {
    let directory = Directory(std::env::temp_dir().join(format!(
        "sesame-mobile-wipe-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |elapsed| elapsed.as_nanos())
    )));
    std::fs::create_dir_all(&directory.0).expect("test directory");
    let vault_path = directory.0.join("vault.sesame");
    build_fixture_vault(&vault_path, 2).expect("fixture vault");
    let vault_text = vault_path.to_string_lossy().into_owned();
    let vault_bytes = std::fs::read(&vault_path).expect("fixture bytes");
    let import_text = directory
        .0
        .join("imported.sesame")
        .to_string_lossy()
        .into_owned();

    let (_, saw) = watched(|| drop(FIXTURE_PASSWORD.as_bytes().to_vec()));
    assert!(saw, "the detector must flag an unwiped password");

    let (session, saw) =
        watched(|| VaultSession::unlock(vault_text.clone(), FIXTURE_PASSWORD.as_bytes().to_vec()));
    assert!(session.is_ok());
    assert!(!saw, "unlock left the password in a freed block");

    let (result, saw) =
        watched(|| VaultSession::unlock(vault_text.clone(), WRONG_PASSWORD.to_vec()));
    assert!(result.is_err());
    assert!(!saw, "a failed unlock left the password in a freed block");

    let (result, saw) = watched(|| {
        import_vault(
            vault_bytes.clone(),
            FIXTURE_PASSWORD.as_bytes().to_vec(),
            import_text.clone(),
        )
    });
    assert!(result.is_ok());
    assert!(!saw, "import left the password in a freed block");

    let (result, saw) = watched(|| {
        import_vault(
            vault_bytes.clone(),
            WRONG_PASSWORD.to_vec(),
            import_text.clone(),
        )
    });
    assert!(result.is_err());
    assert!(!saw, "a failed import left the password in a freed block");

    let mut not_utf8 = FIXTURE_PASSWORD.as_bytes().to_vec();
    not_utf8.push(0xff);
    let (result, saw) = watched(|| VaultSession::unlock(vault_text.clone(), not_utf8));
    assert!(result.is_err());
    assert!(!saw, "a rejected password was left in a freed block");

    let (result, saw) = watched(|| VaultSession::unlock(vault_text.clone(), oversized_password()));
    assert!(result.is_err());
    assert!(!saw, "an oversized password was left in a freed block");
}
