package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler

const val CLIPBOARD_CLEAR_MS: Long = 30_000
const val LATE_CLEAR_LIMIT_MS: Long = 10L * 60 * 1000
const val CLIPBOARD_RETRY_MS: Long = 5L * 60 * 1000
const val CLIPBOARD_RECORD_LIFETIME_MS: Long = 60L * 60 * 1000
const val LAST_CLEAR_LIMIT_MS: Long = 2L * 60 * 60 * 1000
const val BOOT_UNKNOWN: Long = -1

sealed interface ClipReading {
    data object Unreadable : ClipReading
    data class Readable(val token: String?) : ClipReading
}

interface ClipboardPort {
    fun put(text: String, token: String)
    fun read(): ClipReading
    fun clear()
    fun watch(onChange: () -> Unit)
}

data class PendingClip(
    val token: String,
    val deadline: Long,
    val boot: Long,
    val blindCleared: Boolean = false,
)

interface PendingClipStore {
    fun load(): PendingClip?
    fun save(clip: PendingClip): Boolean
    fun remove()
}

interface ClearAlarm {
    fun schedule(atElapsedMs: Long)
    fun cancel()
}

sealed interface ClipStep {
    data object Nothing : ClipStep
    data object Clear : ClipStep
    data object Forget : ClipStep
    data object BlindClear : ClipStep
    data class Arm(val at: Long) : ClipStep
}

object ClipClearRule {
    fun decide(
        pending: PendingClip?,
        now: Long,
        boot: Long,
        scheduled: Boolean = false,
        read: () -> ClipReading,
    ): ClipStep {
        if (pending == null) return ClipStep.Nothing
        if (bootChanged(pending.boot, boot) || pending.deadline > now + CLIPBOARD_CLEAR_MS) return ClipStep.Forget
        val expired = now >= pending.deadline
        return when (val reading = read()) {
            is ClipReading.Readable -> when {
                reading.token != pending.token -> ClipStep.Forget
                expired -> ClipStep.Clear
                else -> ClipStep.Arm(pending.deadline)
            }
            ClipReading.Unreadable -> when {
                !expired -> ClipStep.Arm(pending.deadline)
                now - pending.deadline > CLIPBOARD_RECORD_LIFETIME_MS -> when {
                    pending.blindCleared -> ClipStep.Forget
                    now - pending.deadline > LAST_CLEAR_LIMIT_MS -> ClipStep.Nothing
                    scheduled -> ClipStep.Clear
                    else -> ClipStep.Arm(now + CLIPBOARD_RETRY_MS)
                }
                pending.blindCleared || now - pending.deadline > LATE_CLEAR_LIMIT_MS -> ClipStep.Arm(now + CLIPBOARD_RETRY_MS)
                else -> ClipStep.BlindClear
            }
        }
    }

    private fun bootChanged(recorded: Long, current: Long): Boolean =
        recorded != BOOT_UNKNOWN && current != BOOT_UNKNOWN && recorded != current
}

class SensitiveClipboard(
    private val port: ClipboardPort,
    private val scheduler: IdleScheduler,
    private val store: PendingClipStore,
    private val alarm: ClearAlarm,
    private val clock: () -> Long,
    private val boot: () -> Long,
    private val newToken: () -> String,
    private val clearAfterMs: Long = CLIPBOARD_CLEAR_MS,
) {
    private var unsaved: PendingClip? = null

    init {
        require(clearAfterMs in 0..CLIPBOARD_CLEAR_MS)
        port.watch { settle() }
    }

    fun copy(text: String) {
        val previous = unsaved ?: store.load()
        val clip = PendingClip(newToken(), clock() + clearAfterMs, boot())
        remember(clip)
        try {
            arm(clip.deadline)
            port.put(text, clip.token)
        } catch (failure: RuntimeException) {
            try {
                restore(previous)
            } catch (restoreFailure: RuntimeException) {
                failure.addSuppressed(restoreFailure)
            }
            throw failure
        }
    }

    fun settle(windowFocused: Boolean = false, scheduled: Boolean = false) {
        val pending = unsaved ?: store.load() ?: return
        val read = {
            when (val reading = port.read()) {
                ClipReading.Unreadable -> if (windowFocused && pending.blindCleared) ClipReading.Readable(null) else reading
                is ClipReading.Readable -> reading
            }
        }
        when (val step = ClipClearRule.decide(pending, clock(), boot(), scheduled, read)) {
            ClipStep.Nothing -> Unit
            ClipStep.Clear -> {
                port.clear()
                forget()
            }
            ClipStep.BlindClear -> {
                port.clear()
                remember(pending.copy(blindCleared = true))
                arm(clock() + CLIPBOARD_RETRY_MS)
            }
            ClipStep.Forget -> forget()
            is ClipStep.Arm -> arm(step.at)
        }
    }

    private fun arm(at: Long) {
        scheduler.cancel()
        scheduler.postDelayed((at - clock()).coerceAtLeast(0)) { settle(scheduled = true) }
        alarm.schedule(at)
    }

    private fun remember(clip: PendingClip) {
        unsaved = if (store.save(clip)) null else clip
    }

    private fun restore(previous: PendingClip?) {
        if (previous == null) {
            forget()
            return
        }
        remember(previous)
        arm(previous.deadline)
    }

    private fun forget() {
        unsaved = null
        store.remove()
        scheduler.cancel()
        alarm.cancel()
    }
}
