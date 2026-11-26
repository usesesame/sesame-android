package app.usesesame.android.clipboard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import app.usesesame.android.sesame
import app.usesesame.android.session.HandlerIdleScheduler
import app.usesesame.android.session.IdleScheduler
import java.io.File
import java.util.UUID

class ClipboardClearReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        context.sesame.clipboard.settle(scheduled = true)
    }
}

class ClipboardClearAlarm(private val context: Context) : ClearAlarm {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun schedule(atElapsedMs: Long) {
        alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, atElapsedMs, operation())
    }

    override fun cancel() {
        alarms.cancel(operation())
    }

    private fun operation(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, ClipboardClearReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

fun pendingClipFile(context: Context): File = File(context.noBackupFilesDir, "clipboard/pending")

fun bootCount(context: Context): Long =
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, BOOT_UNKNOWN.toInt()).toLong()

fun createSensitiveClipboard(
    context: Context,
    scheduler: IdleScheduler = HandlerIdleScheduler(),
    clearAfterMs: Long = CLIPBOARD_CLEAR_MS,
): SensitiveClipboard {
    val appContext = context.applicationContext
    return SensitiveClipboard(
        port = AndroidClipboardPort(appContext),
        scheduler = scheduler,
        store = PendingClipFile(pendingClipFile(appContext)),
        alarm = ClipboardClearAlarm(appContext),
        clock = SystemClock::elapsedRealtime,
        boot = { bootCount(appContext) },
        newToken = { UUID.randomUUID().toString() },
        clearAfterMs = clearAfterMs,
    )
}
