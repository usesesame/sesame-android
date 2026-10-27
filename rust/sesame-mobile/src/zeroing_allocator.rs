use std::alloc::{GlobalAlloc, Layout, System};
use std::ptr::{copy_nonoverlapping, null_mut};

use zeroize::Zeroize;

pub(crate) struct ZeroingAllocator<Inner = System> {
    inner: Inner,
}

impl<Inner> ZeroingAllocator<Inner> {
    pub(crate) const fn new(inner: Inner) -> Self {
        Self { inner }
    }
}

fn wipe_block(pointer: *mut u8, size: usize) {
    let block = unsafe { std::slice::from_raw_parts_mut(pointer, size) };
    block.zeroize();
}

unsafe impl<Inner: GlobalAlloc> GlobalAlloc for ZeroingAllocator<Inner> {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        unsafe { self.inner.alloc(layout) }
    }

    unsafe fn alloc_zeroed(&self, layout: Layout) -> *mut u8 {
        unsafe { self.inner.alloc_zeroed(layout) }
    }

    unsafe fn dealloc(&self, pointer: *mut u8, layout: Layout) {
        wipe_block(pointer, layout.size());
        unsafe { self.inner.dealloc(pointer, layout) }
    }

    unsafe fn realloc(&self, pointer: *mut u8, layout: Layout, new_size: usize) -> *mut u8 {
        let Ok(replacement_layout) = Layout::from_size_align(new_size, layout.align()) else {
            return null_mut();
        };
        let replacement = unsafe { self.alloc(replacement_layout) };
        if replacement.is_null() {
            return null_mut();
        }
        unsafe {
            copy_nonoverlapping(pointer, replacement, layout.size().min(new_size));
            self.dealloc(pointer, layout);
        }
        replacement
    }
}

#[cfg(feature = "zeroing-allocator")]
#[global_allocator]
static PROCESS_ALLOCATOR: ZeroingAllocator = ZeroingAllocator::new(System);

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};

    struct KeepsFreedBlocks {
        freed: AtomicUsize,
    }

    unsafe impl GlobalAlloc for KeepsFreedBlocks {
        unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
            unsafe { System.alloc(layout) }
        }

        unsafe fn dealloc(&self, _pointer: *mut u8, _layout: Layout) {
            self.freed.fetch_add(1, Ordering::SeqCst);
        }
    }

    fn keeping() -> ZeroingAllocator<KeepsFreedBlocks> {
        ZeroingAllocator::new(KeepsFreedBlocks {
            freed: AtomicUsize::new(0),
        })
    }

    fn filled_block(
        allocator: &ZeroingAllocator<KeepsFreedBlocks>,
        size: usize,
        align: usize,
    ) -> (*mut u8, Layout) {
        let layout = Layout::from_size_align(size, align).expect("layout");
        let pointer = unsafe { allocator.alloc(layout) };
        assert!(!pointer.is_null());
        unsafe { std::ptr::write_bytes(pointer, 0xa5, size) };
        (pointer, layout)
    }

    fn contents(pointer: *const u8, size: usize) -> Vec<u8> {
        unsafe { std::slice::from_raw_parts(pointer, size) }.to_vec()
    }

    #[test]
    fn dealloc_zeroes_the_whole_block_before_the_inner_free() {
        let allocator = keeping();
        for (size, align) in [(1, 1), (24, 8), (4096, 16), (70_000, 64)] {
            let (pointer, layout) = filled_block(&allocator, size, align);
            unsafe { allocator.dealloc(pointer, layout) };
            assert!(contents(pointer, size).iter().all(|byte| *byte == 0));
        }
        assert_eq!(allocator.inner.freed.load(Ordering::SeqCst), 4);
    }

    #[test]
    fn growing_realloc_keeps_the_contents_and_zeroes_the_old_block() {
        let allocator = keeping();
        let (old, layout) = filled_block(&allocator, 32, 8);
        let grown = unsafe { allocator.realloc(old, layout, 4096) };
        assert!(!grown.is_null());
        assert_ne!(grown, old);
        assert!(contents(grown, 32).iter().all(|byte| *byte == 0xa5));
        assert!(contents(old, 32).iter().all(|byte| *byte == 0));
        assert_eq!(allocator.inner.freed.load(Ordering::SeqCst), 1);
    }

    #[test]
    fn shrinking_realloc_keeps_the_prefix_and_zeroes_the_old_block() {
        let allocator = keeping();
        let (old, layout) = filled_block(&allocator, 4096, 8);
        let shrunk = unsafe { allocator.realloc(old, layout, 16) };
        assert!(!shrunk.is_null());
        assert!(contents(shrunk, 16).iter().all(|byte| *byte == 0xa5));
        assert!(contents(old, 4096).iter().all(|byte| *byte == 0));
    }

    #[test]
    fn realloc_with_an_invalid_new_size_returns_null_and_keeps_the_block() {
        let allocator = keeping();
        let (pointer, layout) = filled_block(&allocator, 32, 8);
        let refused = unsafe { allocator.realloc(pointer, layout, usize::MAX) };
        assert!(refused.is_null());
        assert!(contents(pointer, 32).iter().all(|byte| *byte == 0xa5));
        assert_eq!(allocator.inner.freed.load(Ordering::SeqCst), 0);
    }

    #[test]
    fn alloc_zeroed_returns_zeroed_memory() {
        let allocator = keeping();
        let layout = Layout::from_size_align(256, 16).expect("layout");
        let pointer = unsafe { allocator.alloc_zeroed(layout) };
        assert!(!pointer.is_null());
        assert!(contents(pointer, 256).iter().all(|byte| *byte == 0));
        unsafe { allocator.dealloc(pointer, layout) };
    }
}
