use std::ffi::c_void;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, MutexGuard, PoisonError};

const MAX_SCANNED_BLOCK: usize = 1 << 20;

unsafe extern "C" {
    fn __libc_free(pointer: *mut c_void);
    fn __libc_malloc(size: usize) -> *mut c_void;
    fn malloc_usable_size(pointer: *mut c_void) -> usize;
}

const KIT_LENGTH: usize = 29;
const KIT_ALPHABET: &[u8; 32] = b"ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

static WATCHING: AtomicBool = AtomicBool::new(false);
static WATCHING_KIT_SHAPE: AtomicBool = AtomicBool::new(false);
static SAW_UNWIPED_NEEDLE: AtomicBool = AtomicBool::new(false);
static NEEDLES: Mutex<Vec<Vec<u8>>> = Mutex::new(Vec::new());
#[allow(dead_code)]
static ONE_TEST_AT_A_TIME: Mutex<()> = Mutex::new(());

fn has_kit_shape(block: &[u8]) -> bool {
    block.windows(KIT_LENGTH).any(|window| {
        window.iter().enumerate().all(|(index, byte)| {
            if index % 6 == 5 {
                *byte == b'-'
            } else {
                KIT_ALPHABET.contains(byte)
            }
        })
    })
}

fn scan_block_about_to_be_released(pointer: *mut c_void) {
    if pointer.is_null() || !WATCHING.load(Ordering::SeqCst) {
        return;
    }
    let size = unsafe { malloc_usable_size(pointer) }.min(MAX_SCANNED_BLOCK);
    let block = unsafe { std::slice::from_raw_parts(pointer.cast::<u8>(), size) };
    if WATCHING_KIT_SHAPE.load(Ordering::SeqCst) && has_kit_shape(block) {
        SAW_UNWIPED_NEEDLE.store(true, Ordering::SeqCst);
    }
    let needles = NEEDLES.lock().unwrap_or_else(PoisonError::into_inner);
    for needle in needles.iter() {
        if block.windows(needle.len()).any(|window| window == needle) {
            SAW_UNWIPED_NEEDLE.store(true, Ordering::SeqCst);
        }
    }
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn free(pointer: *mut c_void) {
    scan_block_about_to_be_released(pointer);
    unsafe { __libc_free(pointer) }
}

#[unsafe(no_mangle)]
pub unsafe extern "C" fn realloc(pointer: *mut c_void, size: usize) -> *mut c_void {
    if pointer.is_null() {
        return unsafe { __libc_malloc(size) };
    }
    if size == 0 {
        unsafe { free(pointer) };
        return std::ptr::null_mut();
    }
    let replacement = unsafe { __libc_malloc(size) };
    if replacement.is_null() {
        return replacement;
    }
    let kept = unsafe { malloc_usable_size(pointer) }.min(size);
    unsafe {
        std::ptr::copy_nonoverlapping(pointer.cast::<u8>(), replacement.cast::<u8>(), kept);
        free(pointer);
    }
    replacement
}

pub fn release_unwiped_copy(bytes: &[u8]) {
    let block = unsafe { __libc_malloc(bytes.len()) };
    assert!(!block.is_null());
    unsafe {
        std::ptr::copy_nonoverlapping(bytes.as_ptr(), block.cast::<u8>(), bytes.len());
        free(block);
    }
}

#[allow(dead_code)]
pub fn one_test_at_a_time() -> MutexGuard<'static, ()> {
    ONE_TEST_AT_A_TIME
        .lock()
        .unwrap_or_else(PoisonError::into_inner)
}

pub fn watched<T>(needles: &[&[u8]], operation: impl FnOnce() -> T) -> (T, bool) {
    watch(needles, false, operation)
}

#[allow(dead_code)]
pub fn watched_for_kits<T>(needles: &[&[u8]], operation: impl FnOnce() -> T) -> (T, bool) {
    watch(needles, true, operation)
}

fn watch<T>(needles: &[&[u8]], kit_shape: bool, operation: impl FnOnce() -> T) -> (T, bool) {
    SAW_UNWIPED_NEEDLE.store(false, Ordering::SeqCst);
    let replacement: Vec<Vec<u8>> = needles.iter().map(|needle| needle.to_vec()).collect();
    let previous = {
        let mut held = NEEDLES.lock().unwrap_or_else(PoisonError::into_inner);
        std::mem::replace(&mut *held, replacement)
    };
    drop(previous);
    WATCHING_KIT_SHAPE.store(kit_shape, Ordering::SeqCst);
    WATCHING.store(true, Ordering::SeqCst);
    let result = operation();
    WATCHING.store(false, Ordering::SeqCst);
    WATCHING_KIT_SHAPE.store(false, Ordering::SeqCst);
    (result, SAW_UNWIPED_NEEDLE.load(Ordering::SeqCst))
}
