package app.usesesame.android.journey

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.PageScreenProbeActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val UI_TIMEOUT_MS = 15_000L
private const val SCROLL_TIMEOUT_MS = 400L
private const val LOGIN_NAME_LABEL = "Login name"
private const val NOTE_LABEL = "Note"
private const val FICTIONAL_LOGIN_NAME = "fictional-login-name"
private const val FICTIONAL_SECRET = "fictional-secret-value-42"
private const val PENDING_SECRET = "Secret pending"
private const val SCROLL_ATTEMPTS = 24

@RunWith(AndroidJUnit4::class)
class PageScreenLayoutTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)

    @Test
    fun constrainedEnlargedPageReachesControlsAndKeepsPendingInput() {
        assertEquals(
            "Layout tests require the isolated application.",
            "app.usesesame.passwords.journey",
            instrumentation.targetContext.packageName,
        )
        ActivityScenario.launch(PageScreenProbeActivity::class.java).use { scenario ->
            field(LOGIN_NAME_LABEL, FICTIONAL_LOGIN_NAME)
            field(Copy.FIELD_PASSWORD, FICTIONAL_SECRET)
            scrollTo(By.text(PENDING_SECRET), up = true)

            scenario.onActivity { it.constrain() }
            device.waitForIdle()

            assertTrue("The primary action is not visible in the constrained page.", visible(By.text(Copy.SAVE)) != null)

            input(NOTE_LABEL)
            scrollTo(By.text(Copy.CANCEL), up = false)

            val name = input(LOGIN_NAME_LABEL)
            assertEquals("Pending login name was lost after the layout change.", FICTIONAL_LOGIN_NAME, name.text)

            val password = input(Copy.FIELD_PASSWORD)
            val masked = password.text
            assertFalse("Pending secret was lost after the layout change.", masked.isNullOrEmpty())
            assertFalse("The password field exposed its pending value.", masked == FICTIONAL_SECRET)

            assertTrue("The primary action moved out of reach while scrolling.", visible(By.text(Copy.SAVE)) != null)
        }
    }

    private fun field(label: String, value: String) {
        input(label).setText(value)
    }

    private fun input(label: String): UiObject2 {
        repeat(SCROLL_ATTEMPTS) {
            try {
                val group = visible(By.desc(label), SCROLL_TIMEOUT_MS)
                val field = if (group?.className == "android.widget.EditText") {
                    group
                } else {
                    group?.parent?.takeIf { it.className == "android.widget.EditText" }
                        ?: group?.findObject(By.clazz("android.widget.EditText"))
                }
                if (field != null && field.visibleBounds.height() > 0) return field
                swipe(up = true)
            } catch (_: StaleObjectException) {
                device.waitForIdle()
            }
        }
        throw AssertionError("Did not reach the $label input by scrolling.")
    }

    private fun scrollTo(selector: BySelector, up: Boolean): UiObject2 {
        visible(selector, SCROLL_TIMEOUT_MS)?.let { return it }
        repeat(SCROLL_ATTEMPTS) {
            swipe(up)
            visible(selector, SCROLL_TIMEOUT_MS)?.let { return it }
        }
        return visible(selector, UI_TIMEOUT_MS)
            ?: throw AssertionError("Did not reach the expected control by scrolling.")
    }

    private fun visible(selector: BySelector, timeout: Long = UI_TIMEOUT_MS): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeout
        while (SystemClock.uptimeMillis() < deadline) {
            val node = device.findObject(selector)
            if (node != null && node.visibleBounds.height() > 0) return node
            SystemClock.sleep(100)
        }
        return null
    }

    private fun swipe(up: Boolean) {
        val scroller = device.wait(Until.findObject(By.scrollable(true)), UI_TIMEOUT_MS)
            ?: throw AssertionError("The constrained page has no scroll region.")
        val area = scroller.visibleBounds
        val distance = minOf(area.height() * 4 / 5, area.width() / 5)
        val top = area.centerY() - distance / 2
        val bottom = top + distance
        val start = if (up) bottom else top
        val end = if (up) top else bottom
        device.swipe(area.centerX(), start, area.centerX(), end, maxOf(35, distance / 3))
        device.waitForIdle()
    }
}
