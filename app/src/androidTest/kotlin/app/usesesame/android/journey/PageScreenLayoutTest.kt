package app.usesesame.android.journey

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.PageScreenProbeActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val UI_TIMEOUT_MS = 15_000L
private const val SCROLL_TIMEOUT_MS = 1_000L
private const val LOGIN_NAME_LABEL = "Login name"
private const val NOTE_LABEL = "Note"
private const val FICTIONAL_LOGIN_NAME = "fictional-login-name"
private const val FICTIONAL_SECRET = "fictional-secret-value-42"
private const val PENDING_SECRET = "Secret pending"
private const val SCROLL_ATTEMPTS = 12

@RunWith(AndroidJUnit4::class)
class PageScreenLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun constrainedEnlargedPageReachesControlsAndKeepsPendingInput() {
        ActivityScenario.launch(PageScreenProbeActivity::class.java).use { scenario ->
            field(LOGIN_NAME_LABEL, FICTIONAL_LOGIN_NAME)
            field(Copy.FIELD_PASSWORD, FICTIONAL_SECRET)
            awaitText(PENDING_SECRET)

            scenario.onActivity { it.constrain() }
            device.waitForIdle()

            assertTrue("The primary action is not visible in the constrained page.", visible(Copy.SAVE) != null)

            scrollTo(NOTE_LABEL, up = true)
            scrollTo(Copy.CANCEL, up = false)

            val name = device.findObject(By.desc(LOGIN_NAME_LABEL))
            assertEquals("Pending login name was lost after the layout change.", FICTIONAL_LOGIN_NAME, name?.text)

            val password = device.findObject(By.desc(Copy.FIELD_PASSWORD))
            assertNotNull("The password field disappeared after the layout change.", password)
            val masked = password?.text
            assertFalse("Pending secret was lost after the layout change.", masked.isNullOrEmpty())
            assertFalse("The password field exposed its pending value.", masked == FICTIONAL_SECRET)

            assertTrue("The primary action moved out of reach while scrolling.", visible(Copy.SAVE) != null)
        }
    }

    private fun field(label: String, value: String) {
        device.wait(Until.findObject(By.desc(label)), UI_TIMEOUT_MS)?.setText(value)
            ?: throw AssertionError("Did not see $label")
    }

    private fun awaitText(text: String) {
        assertTrue("Did not see $text", device.wait(Until.hasObject(By.text(text)), UI_TIMEOUT_MS))
    }

    private fun scrollTo(text: String, up: Boolean) {
        if (visible(text, SCROLL_TIMEOUT_MS) != null) return
        repeat(SCROLL_ATTEMPTS) {
            swipe(up)
            if (visible(text, SCROLL_TIMEOUT_MS) != null) return
        }
        assertNotNull("Did not reach $text by scrolling.", visible(text, UI_TIMEOUT_MS))
    }

    private fun visible(text: String, timeout: Long = UI_TIMEOUT_MS): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            val node = device.findObject(By.text(text))
            if (node != null && node.visibleBounds.height() > 0) return node
            SystemClock.sleep(100)
        }
        return null
    }

    private fun swipe(up: Boolean) {
        val saveTop = device.findObject(By.text(Copy.SAVE))?.visibleBounds?.top
            ?: (device.displayHeight * 2 / 3)
        val top = maxOf(device.displayHeight / 10, 1)
        val bottom = maxOf(top + 80, saveTop - 40)
        val x = device.displayWidth / 2
        if (up) {
            device.swipe(x, bottom, x, top, 20)
        } else {
            device.swipe(x, top, x, bottom, 20)
        }
    }
}
