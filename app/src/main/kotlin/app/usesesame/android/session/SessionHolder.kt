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
) {
    private val monitor = Any()
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private var session: VaultSessionHandle? = null
    private var lastUse = 0L
    private var epoch = 0L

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

    fun currentEpoch(): Long = synchronized(monitor) { epoch }

    fun onUserInteraction() {
        var expired = false
        synchronized(monitor) {
            expired = expireIfIdleLocked()
            if (session != null) touchLocked()
        }
        if (expired) notifyLocked()
    }

    fun setIdleTimeoutMs(timeoutMs: Long) {
        require(timeoutMs in 1..900_000)
        val expired: Boolean
        synchronized(monitor) {
            idleTimeoutMs = timeoutMs
            expired = expireIfIdleLocked()
            if (session != null) {
                scheduler.cancel()
                val remaining = (timeoutMs - (clock() - lastUse).coerceAtLeast(0)).coerceAtLeast(0)
                scheduler.postDelayed(remaining) { checkIdle() }
            }
        }
        if (expired) notifyLocked()
    }

    fun adopt(opened: VaultSessionHandle, startEpoch: Long) {
        install(opened, startEpoch)
    }

    private fun install(opened: VaultSessionHandle, startEpoch: Long): Long {
        var replaced: VaultSessionHandle? = null
        var discard = false
        synchronized(monitor) {
            if (epoch != startEpoch) {
                discard = true
            } else {
                replaced = session
                session = opened
                epoch++
                touchLocked()
            }
        }
        if (discard) {
            closeQuietly(opened)
            throw VaultException(VaultErrorKind.Locked)
        }
        replaced?.let { closeQuietly(it) }
        return startEpoch + 1
    }

    fun isUnlocked(): Boolean {
        val expired: Boolean
        val unlocked: Boolean
        synchronized(monitor) {
            expired = expireIfIdleLocked()
            unlocked = session != null
        }
        if (expired) notifyLocked()
        return unlocked
    }

    fun <T> withSession(touch: Boolean = true, block: (VaultSessionHandle) -> T): T {
        var expired = false
        try {
            return synchronized(monitor) {
                expired = expireIfIdleLocked()
                val active = session ?: throw VaultException(VaultErrorKind.Locked)
                if (touch) touchLocked()
                block(active)
            }
        } finally {
            if (expired) notifyLocked()
        }
    }

    fun <T> withSessionAtEpoch(expectedEpoch: Long, block: (VaultSessionHandle) -> T): T =
        withSession(touch = false) {
            if (epoch != expectedEpoch) throw VaultException(VaultErrorKind.Locked)
            block(it)
        }

    fun lock() {
        val changed = synchronized(monitor) { lockLocked() }
        if (changed) notifyLocked()
    }

    fun addLockListener(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    private fun checkIdle() {
        val expired = synchronized(monitor) { expireIfIdleLocked() }
        if (expired) notifyLocked()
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
        return true
    }

    private fun notifyLocked() {
        listeners.forEach { it() }
    }

    private fun closeQuietly(handle: VaultSessionHandle) {
        runCatching { handle.close() }
    }
}
