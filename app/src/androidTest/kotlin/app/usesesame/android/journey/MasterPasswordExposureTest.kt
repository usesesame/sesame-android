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
import app.usesesame.android.autofill.FillActivity
import app.usesesame.android.sesame
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.PageScreenProbeActivity
import app.usesesame.android.vault.VaultErrorKind
import java.util.Locale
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
private const val SETTLE_MS = 2_000L
private const val WRONG_PASSWORD = "fictional-wrong-value-0"
private const val UNLOCK_TIMEOUT_MS = 30_000L
private const val SAVE_UI_LOG_FILTER = "SaveUi:I AutofillSession:V"
private const val SAVE_UI_MESSAGE = "Showing save dialog"
private const val LOG_MARKER_TAG = "SesameExposureTest"
private const val PROBE_FIELD_LABEL = "Login name"
private val SHOWS_SAVE_UI_TRUE = Regex("""showsSaveUi\s*:\s*true""", RegexOption.IGNORE_CASE)
private val FOCUS_LINE = Regex("""mCurrentFocus=(\S.*)""")
private val SESSION_UID = Regex("""^\s+uid: (\d+)$""")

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
        launchMain().use { scenario ->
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
        launchMain().use { scenario ->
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
        launchMain().use { scenario ->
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

    @Test
    fun autofillAndContentCaptureAreOffForMainActivity() {
        launchMain().use { scenario ->
            awaitField()
            assertWindowHardened(scenario)
        }
    }

    @Test
    fun autofillAndContentCaptureAreOffForFillActivity() {
        ActivityScenario.launch(FillActivity::class.java).use { scenario ->
            awaitSesameFocus()
            assertWindowHardened(scenario)
        }
    }

    @Test
    fun theMasterPasswordFieldStartsNoAutofillSession() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertNoAutofillSession("after the unlock screen focused its master password field")
        }
    }

    @Test
    fun aTextFieldStartsNoAutofillSession() {
        ActivityScenario.launch(PageScreenProbeActivity::class.java).use {
            device.wait(Until.findObject(By.desc(PROBE_FIELD_LABEL)), UI_TIMEOUT_MS)?.click()
                ?: throw AssertionError("The probe page shows no \"$PROBE_FIELD_LABEL\" field.")
            assertNoAutofillSession("after a text field took focus")
        }
    }

    @Test
    fun noAutofillSaveRequestForTheMasterPassword() {
        val logStart = String.format(Locale.US, "%.3f", System.currentTimeMillis() / 1000.0)
        val logMarker = "start-$logStart"
        shell("log -t $LOG_MARKER_TAG $logMarker")
        launchMain().use { scenario ->
            awaitField()
            focusField()
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)
            assertNoSaveUi(logStart, logMarker, "after the password was typed")

            focusField()
            shell("input text $WRONG_PASSWORD")
            clickUnlock()
            awaitText(Copy.errorMessage(VaultErrorKind.UnlockFailed), UNLOCK_TIMEOUT_MS)
            assertNoSaveUi(logStart, logMarker, "after a wrong password was submitted")

            focusField()
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)
            scenario.recreate()
            awaitField()
            assertNoSaveUi(logStart, logMarker, "after the activity was recreated")

            focusField()
            shell("input text $MASTER_PASSWORD")
            awaitTyped(scenario, MASTER_PASSWORD.length)
            scenario.close()
            assertNoSaveUi(logStart, logMarker, "after the activity finished")
        }
    }

    private fun clickUnlock() {
        device.wait(Until.findObject(By.text(Copy.UNLOCK)), UI_TIMEOUT_MS)?.click()
            ?: throw AssertionError("Sesame shows no \"${Copy.UNLOCK}\" button.")
    }

    private fun awaitText(text: String, timeoutMs: Long) {
        assertTrue("Sesame never showed \"$text\".", device.wait(Until.hasObject(By.text(text)), timeoutMs))
    }

    private fun assertNoSaveUi(logStart: String, logMarker: String, moment: String) {
        SystemClock.sleep(SETTLE_MS)
        val log = shell("logcat -d -t $logStart -s $SAVE_UI_LOG_FILTER $LOG_MARKER_TAG:I")
        assertTrue("The bounded log read did not include its start marker.", log.contains(logMarker))
        val saveLines = log.lineSequence().filter { it.contains(SAVE_UI_MESSAGE) }.toList()
        assertTrue(
            "The system showed a save dialog $moment while only Sesame was driven:\n${saveLines.joinToString("\n")}",
            saveLines.isEmpty(),
        )
        val shown = shell("dumpsys autofill").lines().filter { SHOWS_SAVE_UI_TRUE.containsMatchIn(it) }
        assertTrue(
            "dumpsys autofill reports a save UI $moment:\n${shown.joinToString("\n") { it.trim() }}",
            shown.isEmpty(),
        )
    }

    private fun assertNoAutofillSession(moment: String) {
        SystemClock.sleep(SETTLE_MS)
        val uid = instrumentation.targetContext.applicationInfo.uid
        val sessions = shell("dumpsys autofill").lines().filter { SESSION_UID.find(it)?.groupValues?.get(1) == uid.toString() }
        assertTrue(
            "An autofill service was handed a Sesame field $moment. Active sessions for uid $uid: ${sessions.size}",
            sessions.isEmpty(),
        )
    }

    private fun <A : android.app.Activity> assertWindowHardened(scenario: ActivityScenario<A>) {
        var autofill = -1
        var capture = -1
        var fieldAutofill: Boolean? = null
        var fieldCapture: Boolean? = null
        var fieldAutofillType: Int? = null
        scenario.onActivity { activity ->
            val decor = activity.window.decorView
            autofill = decor.importantForAutofill
            capture = decor.importantForContentCapture
            findEditText(decor)?.let {
                fieldAutofill = it.isImportantForAutofill
                fieldCapture = it.isImportantForContentCapture
                fieldAutofillType = it.autofillType
            }
        }
        assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS, autofill)
        assertEquals(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS, capture)
        fieldAutofill?.let { assertFalse("The text field is still offered to autofill.", it) }
        fieldCapture?.let { assertFalse("The text field is still offered to content capture.", it) }
        fieldAutofillType?.let { assertEquals("The text field still reports an autofill type.", View.AUTOFILL_TYPE_NONE, it) }
    }

    private fun launchMain(): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            awaitSesameFocus()
        } catch (failure: Throwable) {
            scenario.close()
            throw failure
        }
        return scenario
    }

    private fun focusedWindow(): String? {
        val values = shell("dumpsys window").lineSequence()
            .mapNotNull { FOCUS_LINE.find(it.trim())?.groupValues?.get(1) }
            .toList()
        if (values.isEmpty()) return null
        return values.firstOrNull { it != "null" } ?: "null"
    }

    private fun awaitSesameFocus() {
        val deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS
        var focused = focusedWindow()
        while (SystemClock.uptimeMillis() < deadline) {
            if (focused == null || focused.contains("${instrumentation.targetContext.packageName}/")) return
            SystemClock.sleep(POLL_INTERVAL_MS)
            focused = focusedWindow()
        }
        throw AssertionError("Sesame's window does not have focus. The focused window is: $focused")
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
        throw AssertionError(
            "Sesame shows no master password field. Is the vault locked and present? Focused window: ${focusedWindow()}",
        )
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
