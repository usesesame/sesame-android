package app.usesesame.android.journey

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsets
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.MainActivity
import app.usesesame.android.sesame
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.PageScreenProbeActivity
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private val PLATFORM_FLAGS = listOf(
    "trigger_fill_request_on_unimportant_view",
    "trigger_fill_request_on_filtered_important_views",
)
private const val FILL_TARGET = "app.usesesame.android.filltarget"
private const val PROBE_FIELD = "Login name"
private const val PROBE_TEXT = "fictional-login-name"
private const val EDIT_TEXT_CLASS = "android.widget.EditText"
private const val AUTOFILL_MENU_ITEM = "Autofill"
private const val PASTE_MENU_ITEM = "Paste"
private const val UI_TIMEOUT_MS = 10_000L
private const val REQUEST_TIMEOUT_MS = 8_000L
private const val SETTLE_MS = 3_000L
private const val POLL_INTERVAL_MS = 200L

@RunWith(AndroidJUnit4::class)
class AutofillIsolationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.sesame
    private val vault = VaultFixture(instrumentation)
    private val sesamePackage = instrumentation.targetContext.packageName
    private val recorder = ComponentName(instrumentation.context, RecordingAutofillService::class.java)
    private var previousService = ""
    private val previousFlags = mutableMapOf<String, String>()
    private var logStart = ""

    @Before
    fun setUp() {
        vault.restore()
        vault.replaceWithFictionalVault()
        device.wakeUp()
        instrumentation.context.packageManager.getServiceInfo(recorder, 0)
        shell("device_config set_sync_disabled_for_tests until_reboot")
        previousService = shell("settings get secure autofill_service").trim()
        PLATFORM_FLAGS.forEach { previousFlags[it] = shell("device_config get autofill $it").trim() }
        shell("settings put secure autofill_service ${recorder.flattenToString()}")
        PLATFORM_FLAGS.forEach { shell("device_config put autofill $it true") }
        assertEquals(recorder.flattenToString(), shell("settings get secure autofill_service").trim())
        PLATFORM_FLAGS.forEach { assertEquals(it, "true", shell("device_config get autofill $it").trim()) }
        logStart = String.format(Locale.US, "%.3f", System.currentTimeMillis() / 1000.0)
    }

    @After
    fun tearDown() {
        try {
            app.sessions.lock()
        } finally {
            if (previousService.isEmpty() || previousService == "null") {
                shell("settings delete secure autofill_service")
            } else {
                shell("settings put secure autofill_service $previousService")
            }
            previousFlags.forEach { (flag, value) ->
                if (value.isEmpty() || value == "null") {
                    shell("device_config delete autofill $flag")
                } else {
                    shell("device_config put autofill $flag $value")
                }
            }
            shell("device_config set_sync_disabled_for_tests none")
            vault.restore()
        }
    }

    @Test
    fun theRecorderSeesAPlainLoginForm() {
        shell("am start -W -n $FILL_TARGET/.LoginActivity")
        try {
            device.wait(Until.findObject(By.pkg(FILL_TARGET).clazz(EDIT_TEXT_CLASS)), UI_TIMEOUT_MS)?.click()
                ?: throw AssertionError("The fill target shows no text field.")
            assertTrue(
                "The recording service never saw the fill target, so this harness cannot see a fill request.",
                awaitRequest("fill $FILL_TARGET"),
            )
        } finally {
            shell("am force-stop $FILL_TARGET")
        }
    }

    @Test
    fun theUnlockScreenSendsNoFillRequest() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val field = device.wait(Until.findObject(By.desc(Copy.MASTER_PASSWORD).focused(true)), UI_TIMEOUT_MS)
            assertTrue("The master password field never took focus.", field != null)
            assertNoRequestFromSesame("after the unlock screen focused its master password field")
        }
    }

    @Test
    fun aTextFieldSendsNoFillRequestAndOffersNoAutofillMenuItem() {
        ActivityScenario.launch(PageScreenProbeActivity::class.java).use { scenario ->
            probeField().click()
            instrumentation.runOnMainSync {
                instrumentation.targetContext.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText(PROBE_FIELD, PROBE_TEXT))
            }
            scenario.onActivity { activity ->
                activity.window.insetsController?.hide(WindowInsets.Type.ime())
            }
            device.waitForIdle()
            probeField().longClick()
            assertTrue(
                "The text menu never opened, so this test checked nothing.",
                device.wait(Until.hasObject(By.text(PASTE_MENU_ITEM)), UI_TIMEOUT_MS),
            )
            assertFalse("The text menu offers \"$AUTOFILL_MENU_ITEM\".", device.hasObject(By.text(AUTOFILL_MENU_ITEM)))
            assertNoRequestFromSesame("after a text field took focus and its menu opened")
        }
    }

    private fun probeField(): UiObject2 {
        val group = device.wait(Until.findObject(By.desc(PROBE_FIELD)), UI_TIMEOUT_MS)
            ?: throw AssertionError("The probe page shows no \"$PROBE_FIELD\" field.")
        if (group.className == EDIT_TEXT_CLASS) return group
        return group.parent?.takeIf { it.className == EDIT_TEXT_CLASS }
            ?: group.findObject(By.clazz(EDIT_TEXT_CLASS))
            ?: throw AssertionError("The \"$PROBE_FIELD\" field has no text input.")
    }

    private fun awaitRequest(line: String): Boolean {
        val deadline = SystemClock.uptimeMillis() + REQUEST_TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (recorded().any { it.endsWith(line) }) return true
            SystemClock.sleep(POLL_INTERVAL_MS)
        }
        return false
    }

    private fun assertNoRequestFromSesame(moment: String) {
        SystemClock.sleep(SETTLE_MS)
        val requests = recorded().filter { it.endsWith("fill $sesamePackage") || it.endsWith("save $sesamePackage") }
        assertTrue(
            "Another autofill service received a Sesame request $moment:\n${requests.joinToString("\n")}",
            requests.isEmpty(),
        )
    }

    private fun recorded(): List<String> =
        shell("logcat -d -t $logStart -s ${RecordingAutofillService.TAG}:I").lines().filter { it.contains("${RecordingAutofillService.TAG}:") }

    private fun shell(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
