package app.usesesame.android.clipboard

import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import app.usesesame.android.ui.PageScreenProbeActivity
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private const val PROBE_COPY_WAIT_MS = 10_000L
private const val NEUTRAL_WINDOW_WAIT_MS = 10_000L
private const val NEUTRAL_WINDOW_POLL_MS = 100L

fun File.isGoneOrMarkedAsBlindCleared(): Boolean = try {
    readLines().getOrNull(3) == "1"
} catch (gone: FileNotFoundException) {
    true
}

fun copyInProbeProcess(context: Context): Boolean {
    val finished = CountDownLatch(1)
    val onFinished = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = finished.countDown()
    }
    context.sendOrderedBroadcast(
        Intent(context, ClipboardProbeReceiver::class.java),
        null,
        onFinished,
        null,
        0,
        null,
        null,
    )
    return finished.await(PROBE_COPY_WAIT_MS, TimeUnit.MILLISECONDS) && pendingClipFile(context).exists()
}

fun readClipTextFromNeutralWindow(manager: ClipboardManager): String? =
    ActivityScenario.launch(PageScreenProbeActivity::class.java).use { scenario ->
        val deadline = SystemClock.elapsedRealtime() + NEUTRAL_WINDOW_WAIT_MS
        var focused = false
        while (!focused && SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity { focused = it.hasWindowFocus() }
            if (!focused) SystemClock.sleep(NEUTRAL_WINDOW_POLL_MS)
        }
        check(focused) { "The neutral window did not get focus." }
        manager.primaryClip?.getItemAt(0)?.text?.toString()
    }
