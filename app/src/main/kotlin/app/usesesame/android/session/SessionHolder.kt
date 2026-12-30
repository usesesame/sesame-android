package app.usesesame.android.session

import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultEngine
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultSessionHandle
import java.util.concurrent.CopyOnWriteArrayList

const val IDLE_TIMEOUT_MS: Long = 5L * 60 * 1000

interface IdleScheduler {
    fun postDelayed(delayMs: Long, action: () -> Unit)
    fun cancel()
}

class SessionHolder(
    private val engine: VaultEngine,
    private val clock: () -> Long,
    private val scheduler: IdleScheduler,
    private var idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
    private val onVaultWrite: (() -> Unit)? = null,
    private val onUnlockRetired: () -> Unit = {},
) {
    private val monitor = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val unlockListeners = CopyOnWriteArrayList<() -> Unit>()
    private var session: VaultSessionHandle? = null
    private var lastUse = 0L
    private var epoch = 0L
    private var notifyingLock = false

    fun unlock(path: String, masterPassword: ByteArray) {
        val startEpoch = currentEpoch()
        val opened = try {
            engine.unlock(path, masterPassword)
        } finally {
            masterPassword.fill(0)
        }
        install(opened, startEpoch)
    }

    fun unlockRecovery(path: String, recoveryKit: ByteArray): Long {
        val startEpoch = currentEpoch()
        val opened = try {
            engine.unlockRecovery(path, recoveryKit)
        } finally {
            recoveryKit.fill(0)
        }
        return install(opened, startEpoch)
    }

    fun unlockWithDeviceKey(path: String, unlockKey: ByteArray, startEpoch: Long) {
        val opened = try {
            engine.unlockWithDeviceKey(path, unlockKey)
        } finally {
            unlockKey.fill(0)
        }
        install(opened, startEpoch)
    }

    fun currentEpoch(): Long = synchronized(monitor) { epoch }

    fun onUserInteraction() {
        synchronized(monitor) {
            expireIfIdleLocked()
            if (session != null) touchLocked()
        }
    }

    fun setIdleTimeoutMs(timeoutMs: Long) {
        require(timeoutMs in 1..900_000)
        synchronized(monitor) {
            idleTimeoutMs = timeoutMs
            expireIfIdleLocked()
            if (session != null) {
                scheduler.cancel()
                val remaining = (timeoutMs - (clock() - lastUse).coerceAtLeast(0)).coerceAtLeast(0)
                scheduler.postDelayed(remaining) { checkIdle() }
            }
        }
    }

    fun adopt(opened: VaultSessionHandle, startEpoch: Long) {
        install(opened, startEpoch)
    }

    private fun install(opened: VaultSessionHandle, startEpoch: Long): Long {
        val writeListener = onVaultWrite
        val installed = if (writeListener == null) {
            opened
        } else {
            NotifyingVaultSession(opened, writeListener, onUnlockRetired)
        }
        var replaced: VaultSessionHandle? = null
        var discard = false
        synchronized(monitor) {
            if (epoch != startEpoch || notifyingLock) {
                discard = true
            } else {
                replaced = session
                session = installed
                epoch++
                touchLocked()
            }
        }
        if (discard) {
            closeQuietly(installed)
            throw VaultException(VaultErrorKind.Locked)
        }
        replaced?.let { closeQuietly(it) }
        unlockListeners.forEach { runCatching { it() } }
        return startEpoch + 1
    }

    fun isUnlocked(): Boolean = synchronized(monitor) {
        expireIfIdleLocked()
        session != null
    }

    fun <T> withSession(touch: Boolean = true, block: (VaultSessionHandle) -> T): T = synchronized(monitor) {
        expireIfIdleLocked()
        val active = session ?: throw VaultException(VaultErrorKind.Locked)
        if (touch) touchLocked()
        block(active)
    }

    fun <T> withSessionAtEpoch(expectedEpoch: Long, block: (VaultSessionHandle) -> T): T =
        withSession(touch = false) {
            if (epoch != expectedEpoch) throw VaultException(VaultErrorKind.Locked)
            block(it)
        }

    fun sessionAtEpoch(expectedEpoch: Long): VaultSessionHandle = synchronized(monitor) {
        expireIfIdleLocked()
        if (epoch != expectedEpoch) throw VaultException(VaultErrorKind.Locked)
        session ?: throw VaultException(VaultErrorKind.Locked)
    }

    fun <T> withEpoch(expectedEpoch: Long, block: () -> T): T = synchronized(monitor) {
        expireIfIdleLocked()
        if (epoch != expectedEpoch) throw VaultException(VaultErrorKind.Locked)
        block()
    }

    fun lock() {
        synchronized(monitor) { lockLocked() }
    }

    fun addLockListener(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun addUnlockListener(listener: () -> Unit): () -> Unit {
        unlockListeners.add(listener)
        return { unlockListeners.remove(listener) }
    }

    private fun checkIdle() {
        synchronized(monitor) { expireIfIdleLocked() }
    }

    private fun touchLocked() {
        lastUse = clock()
        scheduler.cancel()
        scheduler.postDelayed(idleTimeoutMs) { checkIdle() }
    }

    private fun expireIfIdleLocked(): Boolean {
        if (session == null) return false
        if (clock() - lastUse < idleTimeoutMs) return false
        return lockLocked()
    }

    private fun lockLocked(): Boolean {
        epoch++
        val active = session ?: return false
        session = null
        scheduler.cancel()
        runCatching { active.lock() }
        closeQuietly(active)
        notifyingLock = true
        try {
            listeners.forEach { runCatching { it() } }
        } finally {
            notifyingLock = false
        }
        return true
    }

    private fun closeQuietly(handle: VaultSessionHandle) {
        runCatching { handle.close() }
    }
}
