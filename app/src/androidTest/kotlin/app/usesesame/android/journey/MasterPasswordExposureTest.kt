package app.usesesame.android.journey

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.usesesame.android.MainActivity
import app.usesesame.android.sesame
import app.usesesame.android.ui.Copy
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val FIELD_CLASS = "android.widget.EditText"
private const val UI_TIMEOUT_MS = 10_000L
private const val POLL_INTERVAL_MS = 100L
private const val LEAK_WINDOW = 8
private const val FIELD_LEAK_WINDOW = 4

private class CapturedEvent(
    val type: Int,
    val className: String?,
    val texts: List<String>,
    val beforeText: String?,
    val contentDescription: String?,
) {
    fun strings(): List<String> = texts + listOfNotNull(beforeText, contentDescription)
}

@RunWith(AndroidJUnit4::class)
class MasterPasswordExposureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation = instrumentation.uiAutomation
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.sesame
    private val vault = VaultFixture(instrumentation)

    @Before
    fun setUp() {
        vault.restore()
        vault.replaceWithFictionalVault()
        device.wakeUp()
    }

    @After
    fun tearDown() {
        try {
            automation.setOnAccessibilityEventListener(null)
            app.sessions.lock()
        } finally {
            vault.restore()
        }
    }

    @Test
    fun accessibilityNodeShowsOnlyMaskedText() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitField()
            focusField()
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)
            val node = awaitField()

            assertTrue("The field must report itself as a password.", node.isPassword)
            assertEquals(Copy.MASTER_PASSWORD, node.contentDescription?.toString())
            val text = node.text?.toString().orEmpty()
            assertFalse("The node text is the typed password.", text == MASTER_PASSWORD)
            assertNoLeak("The node text", listOf(text), FIELD_LEAK_WINDOW)
        }
    }

    @Test
    fun accessibilityEventsNeverCarryThePassword() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitField()
            focusField()
            val events = CopyOnWriteArrayList<CapturedEvent>()
            automation.setOnAccessibilityEventListener { event ->
                events += CapturedEvent(
                    type = event.eventType,
                    className = event.className?.toString(),
                    texts = event.text.map { it.toString() },
                    beforeText = event.beforeText?.toString(),
                    contentDescription = event.contentDescription?.toString(),
                )
            }
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)
            device.waitForIdle()
            automation.setOnAccessibilityEventListener(null)

            val captured = events.toList()
            assertTrue(
                "No text changed event arrived, so this test checked nothing.",
                captured.any { it.type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED && it.className == FIELD_CLASS },
            )
            captured.forEach { event ->
                assertNoLeak("An event of type ${event.type}", event.strings(), LEAK_WINDOW)
                if (event.className == FIELD_CLASS) {
                    assertNoLeak("A field event of type ${event.type}", event.strings(), FIELD_LEAK_WINDOW)
                }
            }
        }
    }

    @Test
    fun recreatingTheActivityEmptiesTheField() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            awaitField()
            focusField()
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)

            scenario.recreate()

            val node = awaitField()
            assertTrue("The recreated field still has text.", node.text.isNullOrEmpty())
            assertEquals("The recreated field still has text.", 0, typedLength(scenario))
        }
    }

    private fun assertNoLeak(what: String, strings: List<String>, window: Int) {
        strings.forEach { text ->
            assertFalse("$what contains the typed password.", text.contains(MASTER_PASSWORD))
            for (start in 0..MASTER_PASSWORD.length - window) {
                val piece = MASTER_PASSWORD.substring(start, start + window)
                assertFalse("$what contains a piece of the typed password.", text.contains(piece))
            }
        }
    }

    private fun focusField() {
        device.wait(Until.findObject(By.desc(Copy.MASTER_PASSWORD)), UI_TIMEOUT_MS)?.click()
            ?: throw AssertionError("Sesame shows no master password field.")
    }

    private fun awaitField(): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            val root = automation.rootInActiveWindow
            val node = root?.let { findField(it) }
            if (node != null) return node
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("Sesame shows no master password field. Is the vault locked and present?")
    }

    private fun typedLength(scenario: ActivityScenario<MainActivity>): Int {
        var length = -1
        scenario.onActivity { activity ->
            val field = findEditText(activity.window.decorView)
            assertNotNull("Sesame shows no text field.", field)
            length = field!!.text.length
        }
        return length
    }

    private fun awaitTyped(scenario: ActivityScenario<MainActivity>, length: Int) {
        val deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (typedLength(scenario) >= length) return
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        throw AssertionError("The field never received $length typed characters.")
    }

    private fun findField(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.className == FIELD_CLASS && node.contentDescription?.toString() == Copy.MASTER_PASSWORD) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findField(child)?.let { return it }
        }
        return null
    }

    private fun findEditText(view: View): EditText? {
        if (view is EditText) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findEditText(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
