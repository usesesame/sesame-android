package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.NoIdleScheduler

class MemoryClipStore : PendingClipStore {
    var clip: PendingClip? = null
    var saveFails = false
    var saves = 0

    override fun load(): PendingClip? = clip

    override fun save(clip: PendingClip): Boolean {
        saves += 1
        if (saveFails) return false
        this.clip = clip
        return true
    }

    override fun remove() {
        clip = null
    }
}

class RecordingAlarm : ClearAlarm {
    var scheduledAt: Long? = null
    var schedules = 0
    var cancels = 0
    var failNextSchedule = false

    override fun schedule(atElapsedMs: Long) {
        schedules += 1
        if (failNextSchedule) {
            failNextSchedule = false
            throw IllegalStateException("The system refused the alarm.")
        }
        scheduledAt = atElapsedMs
    }

    override fun cancel() {
        cancels += 1
        scheduledAt = null
    }
}

fun testClipboard(
    port: ClipboardPort,
    scheduler: IdleScheduler = NoIdleScheduler(),
    newToken: () -> String = { "token" },
    store: PendingClipStore = MemoryClipStore(),
    alarm: ClearAlarm = RecordingAlarm(),
    clock: () -> Long = { 0L },
    boot: () -> Long = { 1L },
    clearAfterMs: Long = CLIPBOARD_CLEAR_MS,
): SensitiveClipboard = SensitiveClipboard(port, scheduler, store, alarm, clock, boot, newToken, clearAfterMs)
