package app.usesesame.android.journey

import android.app.Activity
import android.graphics.Rect
import android.os.SystemClock
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2

private const val POLL_MS = 50L
private const val STILL_MS = 300L

internal fun UiDevice.tapWhenStill(timeoutMs: Long, target: UiDevice.() -> UiObject2?): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    var last: Rect? = null
    var stillSince = 0L
    while (SystemClock.uptimeMillis() < deadline) {
        try {
            val found = target()
            val bounds = found?.visibleBounds
            val now = SystemClock.uptimeMillis()
            if (bounds == null || bounds != last) {
                last = bounds
                stillSince = now
            } else if (now - stillSince >= STILL_MS) {
                found.click()
                return true
            }
        } catch (_: StaleObjectException) {
            last = null
        }
        SystemClock.sleep(POLL_MS)
    }
    return false
}

internal fun <A : Activity> ActivityScenario<A>.awaitKeyboard(timeoutMs: Long): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < deadline) {
        var shown = false
        onActivity { shown = it.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true }
        if (shown) return true
        SystemClock.sleep(POLL_MS)
    }
    return false
}
