use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use sesame_sync::coordinator::Coordinator;

use crate::sync::{
    SyncDeviceProtector, SyncHttpRequest, SyncHttpResponse, SyncProtectionError, SyncTransport,
    SyncTransportError,
};

#[derive(Default)]
pub(crate) struct Retirement {
    retired: AtomicBool,
}

impl Retirement {
    pub(crate) fn retire(&self) {
        self.retired.store(true, Ordering::SeqCst);
    }

    pub(crate) fn is_retired(&self) -> bool {
        self.retired.load(Ordering::SeqCst)
    }

    pub(crate) fn reopen_when_idle(&self, coordinator: &Coordinator) {
        if let Some(_idle) = coordinator.begin_manual() {
            self.retired.store(false, Ordering::SeqCst);
        }
    }
}

pub(crate) struct RetirableTransport {
    pub(crate) inner: Arc<dyn SyncTransport>,
    pub(crate) retirement: Arc<Retirement>,
}

impl SyncTransport for RetirableTransport {
    fn execute(&self, request: SyncHttpRequest) -> Result<SyncHttpResponse, SyncTransportError> {
        if self.retirement.is_retired() {
            return Err(SyncTransportError::Offline);
        }
        self.inner.execute(request)
    }
}

pub(crate) struct RetirableProtector {
    pub(crate) inner: Arc<dyn SyncDeviceProtector>,
    pub(crate) retirement: Arc<Retirement>,
}

impl SyncDeviceProtector for RetirableProtector {
    fn protect(&self, plaintext: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        if self.retirement.is_retired() {
            return Err(SyncProtectionError::Unavailable);
        }
        self.inner.protect(plaintext)
    }

    fn unprotect(&self, blob: Vec<u8>) -> Result<Vec<u8>, SyncProtectionError> {
        self.inner.unprotect(blob)
    }

    fn ensure_available(&self) -> Result<(), SyncProtectionError> {
        self.inner.ensure_available()
    }

    fn create_key(&self) -> Result<(), SyncProtectionError> {
        if self.retirement.is_retired() {
            return Err(SyncProtectionError::Unavailable);
        }
        self.inner.create_key()
    }

    fn delete_key(&self) -> Result<bool, SyncProtectionError> {
        self.inner.delete_key()
    }
}
