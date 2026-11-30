use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::time::{Duration, Instant};

use sesame_sync::coordinator::Coordinator;

use crate::sync::{
    SyncDeviceProtector, SyncHttpRequest, SyncHttpResponse, SyncProtectionError, SyncTransport,
    SyncTransportError,
};

pub(crate) const REMOVAL_SERVER_BUDGET: Duration = Duration::from_secs(20);

#[derive(Clone, Copy)]
enum ServerTime {
    Unlimited,
    StartsAtFirstCall,
    EndsAt(Instant),
}

pub(crate) struct Retirement {
    retired: AtomicBool,
    server_time: Mutex<ServerTime>,
    server_budget_millis: AtomicU64,
}

impl Default for Retirement {
    fn default() -> Self {
        Self {
            retired: AtomicBool::new(false),
            server_time: Mutex::new(ServerTime::Unlimited),
            server_budget_millis: AtomicU64::new(REMOVAL_SERVER_BUDGET.as_millis() as u64),
        }
    }
}

impl Retirement {
    pub(crate) fn limit_server_time(&self) {
        *self.server_time.lock().unwrap_or_else(|e| e.into_inner()) = ServerTime::StartsAtFirstCall;
    }

    pub(crate) fn end_server_time(&self) {
        *self.server_time.lock().unwrap_or_else(|e| e.into_inner()) = ServerTime::Unlimited;
    }

    #[cfg(test)]
    pub(crate) fn set_server_budget(&self, budget: Duration) {
        self.server_budget_millis
            .store(budget.as_millis() as u64, Ordering::SeqCst);
    }

    fn server_deadline(&self) -> Option<Instant> {
        let mut time = self.server_time.lock().unwrap_or_else(|e| e.into_inner());
        match *time {
            ServerTime::Unlimited => None,
            ServerTime::EndsAt(deadline) => Some(deadline),
            ServerTime::StartsAtFirstCall => {
                let budget =
                    Duration::from_millis(self.server_budget_millis.load(Ordering::SeqCst));
                let deadline = Instant::now() + budget;
                *time = ServerTime::EndsAt(deadline);
                Some(deadline)
            }
        }
    }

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

pub(crate) struct DeadlineTransport {
    pub(crate) inner: Arc<dyn SyncTransport>,
    pub(crate) retirement: Arc<Retirement>,
}

impl SyncTransport for DeadlineTransport {
    fn execute(&self, request: SyncHttpRequest) -> Result<SyncHttpResponse, SyncTransportError> {
        let Some(deadline) = self.retirement.server_deadline() else {
            return self.inner.execute(request);
        };
        let remaining = deadline.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            return Err(SyncTransportError::Timeout);
        }
        let (reply, answer) = mpsc::channel();
        let transport = Arc::clone(&self.inner);
        std::thread::Builder::new()
            .name("sesame-removal-request".to_string())
            .spawn(move || {
                let _ = reply.send(transport.execute(request));
            })
            .map_err(|_| SyncTransportError::Offline)?;
        match answer.recv_timeout(remaining) {
            Ok(result) => result,
            Err(mpsc::RecvTimeoutError::Timeout) => Err(SyncTransportError::Timeout),
            Err(mpsc::RecvTimeoutError::Disconnected) => Err(SyncTransportError::Offline),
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
