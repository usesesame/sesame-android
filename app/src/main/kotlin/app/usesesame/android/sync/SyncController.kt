package app.usesesame.android.sync

import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.VaultSessionHandle
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConflictDetails
import uniffi.sesame_mobile.SyncConflictResolution
import uniffi.sesame_mobile.SyncInspection
import uniffi.sesame_mobile.SyncJoinStatus
import uniffi.sesame_mobile.SyncLinkStatus
import uniffi.sesame_mobile.SyncOutcome
import uniffi.sesame_mobile.SyncRestoreResult
import uniffi.sesame_mobile.SyncRunStatus
import uniffi.sesame_mobile.SyncTakeKeyResult

class SyncController(
    private val gateway: SyncGateway,
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val authority: SyncAuthority,
    private val wallClock: () -> Long = System::currentTimeMillis,
) {
    private val monitor = Any()
    private var lastRun: SyncRunSummary? = null
    private var blocker = SyncBlocker.None
    private var debounce: (() -> Unit)? = null
    private var syncRunning = false
    private var joinRunning = false
    private var accountRunning = false
    private var savePending = false
    private var closed = false

    fun lastRun(): SyncRunSummary? = synchronized(monitor) { lastRun }

    fun blocker(): SyncBlocker = synchronized(monitor) { blocker }

    fun isJoined(): Boolean = runCatching {
        gateway.localStatus().let { it.enrolled && it.joined }
    }.getOrDefault(false)

    fun load(onDone: (Result<SyncOverview>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = try {
                val overview = readOverview()
                Result.success(
                    if (overview.configured && !overview.joined) {
                        overview.copy(phoneItemCount = readWithSession(token) { it.backupStatus().itemCount }.getOrNull())
                    } else {
                        overview
                    },
                )
            } catch (error: Throwable) {
                Result.failure(error)
            }
            deliver(token, result, mutate = false, onDone)
        }
    }

    fun inspectServer(input: String, onDone: (Result<SyncInspection>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = try {
                Result.success(gateway.inspectCustomServer(input))
            } catch (error: Throwable) {
                Result.failure(error)
            }
            deliver(token, result, mutate = false, onDone)
        }
    }

    fun linkOfficial(
        code: String,
        deviceName: String,
        onDone: (Result<SyncLinkStatus>) -> Unit,
    ) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = try {
                Result.success(gateway.linkOfficial(code, deviceName))
            } catch (error: Throwable) {
                Result.failure(error)
            }
            deliver(token, result, mutate = true) { delivered ->
                if (delivered.isSuccess) resetAfterLink()
                onDone(delivered)
            }
        }
    }

    fun linkCustomServer(
        input: String,
        code: String,
        confirmedFingerprint: String,
        deviceName: String,
        onDone: (Result<SyncLinkStatus>) -> Unit,
    ) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = try {
                Result.success(gateway.linkCustomServer(input, code, confirmedFingerprint, deviceName))
            } catch (error: Throwable) {
                Result.failure(error)
            }
            deliver(token, result, mutate = true) { delivered ->
                if (delivered.isSuccess) resetAfterLink()
                onDone(delivered)
            }
        }
    }

    fun join(
        code: String,
        deviceName: String,
        masterPassword: ByteArray,
        keepRecoveryKit: ByteArray? = null,
        onDone: (Result<SyncJoinStatus>) -> Unit,
    ) {
        val token = authority.snapshot()
        val started = synchronized(monitor) {
            if (closed || joinRunning || syncRunning || accountRunning) {
                false
            } else {
                joinRunning = true
                true
            }
        }
        if (!started) {
            masterPassword.fill(0)
            keepRecoveryKit?.fill(0)
            onDone(Result.failure(SyncException(SyncErrorKind.Busy)))
            return
        }
        scheduler.runInBackground {
            val result = try {
                withBorrowedSession(token) {
                    gateway.joinWithCode(it, code, deviceName, masterPassword, keepRecoveryKit)
                }
            } finally {
                masterPassword.fill(0)
                keepRecoveryKit?.fill(0)
            }
            deliver(token, result, mutate = true) { delivered ->
                synchronized(monitor) { joinRunning = false }
                if (delivered.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.IdentityLost) {
                    synchronized(monitor) { blocker = SyncBlocker.IdentityLost }
                }
                delivered.getOrNull()?.let { joined ->
                    val now = (wallClock() / 1000).toULong()
                    synchronized(monitor) {
                        blocker = SyncBlocker.None
                        lastRun = SyncRunSummary(
                            outcome = SyncOutcome.PULLED,
                            revision = joined.revision,
                            deviceCount = 0,
                            lastConfirmedAt = now,
                            peerConfirmedAt = null,
                        )
                    }
                    scheduleAuto()
                }
                onDone(delivered)
            }
        }
    }

    fun cancelJoin() {
        scheduler.runInBackground { runCatching { gateway.cancelJoin() } }
    }

    fun syncNow(onDone: (Result<SyncRunSummary>) -> Unit) {
        startSync(onDone)
    }

    fun conflictDetails(onDone: (Result<SyncConflictDetails>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.conflictDetails(it) }
            deliver(token, result, mutate = false, onDone)
        }
    }

    fun resolveConflict(
        keep: SyncConflictChoice,
        onDone: (Result<SyncConflictResolution>) -> Unit,
    ) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.resolveConflict(it, keep) }
            deliver(token, result, mutate = true) { delivered ->
                delivered.getOrNull()?.let { resolved ->
                    val now = (wallClock() / 1000).toULong()
                    val previous = synchronized(monitor) { lastRun }
                    synchronized(monitor) {
                        blocker = SyncBlocker.None
                        lastRun = SyncRunSummary(
                            outcome = if (keep == SyncConflictChoice.THIS_DEVICE) {
                                SyncOutcome.PUSHED
                            } else {
                                SyncOutcome.PULLED
                            },
                            revision = resolved.revision,
                            deviceCount = previous?.deviceCount ?: 0,
                            lastConfirmedAt = now,
                            peerConfirmedAt = previous?.peerConfirmedAt,
                        )
                    }
                }
                onDone(delivered)
            }
        }
    }

    fun listConflictBackups(onDone: (Result<List<SyncConflictBackup>>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.listConflictBackups(it) }
            deliver(token, result, mutate = false, onDone)
        }
    }

    fun restoreConflictBackup(name: String, onDone: (Result<SyncRestoreResult>) -> Unit) {
        val token = authority.snapshot()
        val started = synchronized(monitor) {
            if (closed || syncRunning || accountRunning) {
                false
            } else {
                true
            }
        }
        if (!started) {
            onDone(Result.failure(SyncException(SyncErrorKind.Busy)))
            return
        }
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.restoreConflictBackup(it, name) }
            deliver(token, result, mutate = true) { delivered ->
                if (delivered.isSuccess) scheduleAuto()
                onDone(delivered)
            }
        }
    }

    fun takeNewKey(masterPassword: ByteArray, onDone: (Result<SyncTakeKeyResult>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = try {
                withBorrowedSession(token) { gateway.takeNewKey(it, masterPassword) }
            } finally {
                masterPassword.fill(0)
            }
            deliver(token, result, mutate = true) { delivered ->
                if (delivered.isSuccess) {
                    synchronized(monitor) { blocker = SyncBlocker.None }
                    scheduleAuto()
                } else if (delivered.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.IdentityLost) {
                    synchronized(monitor) { blocker = SyncBlocker.IdentityLost }
                }
                onDone(delivered)
            }
        }
    }

    fun pendingRecoveryKit(onDone: (Result<SyncTakeKeyResult?>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.pendingRecoveryKit(it) }
            deliver(token, result, mutate = false, onDone)
        }
    }

    fun acknowledgeRecoveryKit(onDone: (Result<Unit>) -> Unit) {
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = readWithSession(token) { gateway.acknowledgeRecoveryKit(it) }
            deliver(token, result, mutate = true, onDone)
        }
    }

    fun leave(masterPassword: ByteArray, onDone: (Result<Boolean>) -> Unit) {
        val token = authority.snapshot()
        val started = synchronized(monitor) {
            if (closed || syncRunning || joinRunning || accountRunning) {
                false
            } else {
                accountRunning = true
                true
            }
        }
        if (!started) {
            masterPassword.fill(0)
            onDone(Result.failure(SyncException(SyncErrorKind.Busy)))
            return
        }
        scheduler.runInBackground {
            val result = try {
                withBorrowedSession(token) { gateway.leave(it, masterPassword) }
            } finally {
                masterPassword.fill(0)
            }
            deliver(token, result, mutate = true) { delivered ->
                synchronized(monitor) { accountRunning = false }
                if (delivered.isSuccess) {
                    cancelDebounce()
                    synchronized(monitor) {
                        blocker = SyncBlocker.None
                        lastRun = null
                    }
                } else if (delivered.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.IdentityLost) {
                    synchronized(monitor) { blocker = SyncBlocker.IdentityLost }
                } else if (delivered.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.KeyChangeUnfinished) {
                    synchronized(monitor) { blocker = SyncBlocker.NeedsNewKey }
                }
                onDone(delivered)
            }
        }
    }

    fun unlink(onDone: (Result<Boolean>) -> Unit) {
        val token = authority.snapshot()
        val started = synchronized(monitor) {
            if (closed || joinRunning || syncRunning || accountRunning) {
                false
            } else {
                accountRunning = true
                true
            }
        }
        if (!started) {
            onDone(Result.failure(SyncException(SyncErrorKind.Busy)))
            return
        }
        scheduler.runInBackground {
            val result = try {
                Result.success(gateway.unlink())
            } catch (error: Throwable) {
                Result.failure(error)
            }
            deliver(token, result, mutate = true) { delivered ->
                synchronized(monitor) { accountRunning = false }
                if (delivered.isSuccess) {
                    cancelDebounce()
                    synchronized(monitor) {
                        blocker = SyncBlocker.None
                        lastRun = null
                    }
                } else if (delivered.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.KeyChangeUnfinished) {
                    synchronized(monitor) { blocker = SyncBlocker.NeedsNewKey }
                }
                onDone(delivered)
            }
        }
    }

    fun onUnlocked() {
        val blocked = synchronized(monitor) {
            if (blocker == SyncBlocker.OtherVault || blocker == SyncBlocker.OtherKey) blocker = SyncBlocker.None
            closed || blocker != SyncBlocker.None
        }
        if (blocked) return
        scheduleAuto()
    }

    fun onVaultSaved() {
        authority.invalidate()
        val state = synchronized(monitor) {
            if (closed || blocker != SyncBlocker.None) return
            savePending = true
            syncRunning
        }
        if (!state) scheduleAuto()
    }

    fun close() {
        val pending = synchronized(monitor) {
            if (closed) return
            closed = true
            val held = debounce
            debounce = null
            held
        }
        pending?.invoke()
    }

    private fun readOverview(): SyncOverview {
        val local = gateway.localStatus()
        if (local.enrolled && local.joined && !local.identityPresent) {
            synchronized(monitor) {
                if (blocker == SyncBlocker.None) blocker = SyncBlocker.IdentityLost
            }
        }
        val connection = gateway.connectionStatus()
        return SyncOverview(
            configured = local.enrolled,
            joined = local.joined,
            identityPresent = local.identityPresent,
            official = connection.serverAddress == null,
            serverAddress = connection.serverAddress,
            serverName = connection.serverName,
            serverFingerprint = connection.serverFingerprint,
            connectionState = connection.state,
            deviceName = connection.deviceName,
            syncAvailable = connection.syncAvailable,
            blocker = synchronized(monitor) { blocker },
        )
    }

    private fun <T> readWithSession(
        token: SyncAuthorityToken,
        block: (VaultSessionHandle) -> T,
    ): Result<T> = withBorrowedSession(token, block)

    private fun <T> withBorrowedSession(
        token: SyncAuthorityToken,
        block: (VaultSessionHandle) -> T,
    ): Result<T> = try {
        val handle = sessions.sessionAtEpoch(token.sessionEpoch)
        authority.requireCurrentGeneration(token)
        Result.success(block(handle))
    } catch (error: Throwable) {
        Result.failure(error)
    }

    private fun <T> deliver(
        token: SyncAuthorityToken,
        result: Result<T>,
        mutate: Boolean,
        onDone: (Result<T>) -> Unit,
    ) {
        scheduler.runOnMain {
            val stopped = synchronized(monitor) { closed }
            if (stopped) return@runOnMain
            if (!authority.isCurrent(token)) {
                onDone(Result.failure(SyncException(SyncErrorKind.Stale)))
                return@runOnMain
            }
            if (mutate) authority.invalidate()
            onDone(result)
        }
    }

    private fun resetAfterLink() {
        synchronized(monitor) {
            blocker = SyncBlocker.None
            lastRun = null
        }
    }

    private fun startSync(onDone: ((Result<SyncRunSummary>) -> Unit)?) {
        val started = synchronized(monitor) {
            if (closed || syncRunning || accountRunning || blocker != SyncBlocker.None) {
                false
            } else {
                syncRunning = true
                true
            }
        }
        if (!started) {
            onDone?.invoke(Result.failure(SyncException(SyncErrorKind.Busy)))
            return
        }
        val token = authority.snapshot()
        scheduler.runInBackground {
            val result = withBorrowedSession(token) { gateway.syncNow(it) }
            scheduler.runOnMain {
                synchronized(monitor) { syncRunning = false }
                if (synchronized(monitor) { closed } || !authority.isCurrent(token)) {
                    val stale = Result.failure<SyncRunSummary>(SyncException(SyncErrorKind.Stale))
                    onDone?.invoke(stale)
                    finishRun()
                    return@runOnMain
                }
                if (result.isSuccess) {
                    val status = result.getOrThrow()
                    val summary = summaryOf(status)
                    synchronized(monitor) {
                        lastRun = summary
                        blocker = status.outcome.blocker()
                    }
                    if (status.outcome == SyncOutcome.PULLED) authority.invalidate()
                    onDone?.invoke(Result.success(summary))
                    finishRun()
                    if (status.outcome in RECHECKED_OUTCOMES) scheduleRetry(status.retryAfterSecs)
                } else {
                    val failure = Result.failure<SyncRunSummary>(result.exceptionOrNull()!!)
                    if (failure.exceptionOrNull()?.toSyncErrorKind() == SyncErrorKind.IdentityLost) {
                        synchronized(monitor) { blocker = SyncBlocker.IdentityLost }
                    }
                    onDone?.invoke(failure)
                    finishRun()
                }
            }
        }
    }

    private fun summaryOf(status: SyncRunStatus) = SyncRunSummary(
        outcome = status.outcome,
        revision = status.revision,
        deviceCount = status.deviceCount.toInt(),
        lastConfirmedAt = status.lastConfirmedAt,
        peerConfirmedAt = status.peerConfirmedAt,
        retryAfterSecs = status.retryAfterSecs,
    )

    private fun scheduleRetry(retryAfterSecs: ULong?) {
        if (synchronized(monitor) { closed || blocker != SyncBlocker.None }) return
        val seconds = (retryAfterSecs ?: DEFAULT_RETRY_SECS).coerceIn(MIN_RETRY_SECS, MAX_RETRY_SECS)
        scheduleAuto(seconds.toLong() * 1000)
    }

    private fun finishRun() {
        val needsAnother = synchronized(monitor) {
            val retry = savePending && !closed && blocker == SyncBlocker.None
            savePending = false
            retry
        }
        if (needsAnother) scheduleAuto()
    }

    private fun scheduleAuto(delayMs: Long = AUTO_SYNC_DELAY_MS) {
        val cancel = scheduler.postDelayed(delayMs) {
            synchronized(monitor) { debounce = null }
            runAutomatic()
        }
        val previous = synchronized(monitor) {
            val held = debounce
            debounce = cancel
            held
        }
        previous?.invoke()
    }

    private fun cancelDebounce() {
        val held = synchronized(monitor) {
            val current = debounce
            debounce = null
            current
        }
        held?.invoke()
    }

    private fun runAutomatic() {
        if (synchronized(monitor) { closed || blocker != SyncBlocker.None }) return
        scheduler.runInBackground {
            val local = try {
                gateway.localStatus()
            } catch (_: Throwable) {
                return@runInBackground
            }
            if (!local.enrolled || !local.joined || !local.identityPresent) return@runInBackground
            if (!sessions.isUnlocked()) return@runInBackground
            startSync(null)
        }
    }

    private companion object {
        const val AUTO_SYNC_DELAY_MS = 2_000L
        const val DEFAULT_RETRY_SECS = 5UL
        const val MIN_RETRY_SECS = 1UL
        const val MAX_RETRY_SECS = 300UL
        val RECHECKED_OUTCOMES = setOf(SyncOutcome.TRY_LATER, SyncOutcome.WAITING_FOR_NEW_KEY)
    }
}
