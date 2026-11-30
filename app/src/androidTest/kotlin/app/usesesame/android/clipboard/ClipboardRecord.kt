package app.usesesame.android.clipboard

import android.content.ClipboardManager
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import app.usesesame.android.ui.PageScreenProbeActivity
import java.io.File
import java.io.FileNotFoundException

private const val NEUTRAL_WINDOW_WAIT_MS = 10_000L
private const val NEUTRAL_WINDOW_POLL_MS = 100L

fun File.isGoneOrMarkedAsBlindCleared(): Boolean = try {
    readLines().getOrNull(3) == "1"
} catch (gone: FileNotFoundException) {
    true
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
