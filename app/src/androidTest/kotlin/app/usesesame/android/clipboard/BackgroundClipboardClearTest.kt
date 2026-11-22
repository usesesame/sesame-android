package app.usesesame.android.clipboard

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Process
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.usesesame.android.MainActivity
import app.usesesame.android.session.HandlerIdleScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val TARGET_PACKAGE = "app.usesesame.android.filltarget"
private const val IN_PROCESS_CLEAR_MS = 3_000L
private const val CLEAR_WAIT_MS = 30_000L
private const val UI_WAIT_MS = 10_000L
private const val POLL_MS = 100L

@RunWith(AndroidJUnit4::class)
class BackgroundClipboardClearTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val record = pendingClipFile(context)
    private var activity: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        check(context.packageName == "app.usesesame.passwords.journey")
        manager.clearPrimaryClip()
        record.delete()
    }

    @After
    fun tearDown() {
        manager.clearPrimaryClip()
        record.delete()
        activity?.close()
        instrumentation.uiAutomation.executeShellCommand("am force-stop $TARGET_PACKAGE").close()
    }

    @Test
    fun theSecretIsClearedOnTimeWhileAnotherAppIsInFront() {
        bringSesameToFront()
        lateinit var clipboard: SensitiveClipboard
        var copiedAt = 0L
        instrumentation.runOnMainSync {
            clipboard = createSensitiveClipboard(context, HandlerIdleScheduler(), IN_PROCESS_CLEAR_MS)
            copiedAt = SystemClock.elapsedRealtime()
            clipboard.copy("fictional-background-secret")
        }
        assertEquals("fictional-background-secret", clipText())
        assertTrue(record.exists())
        bringTargetToFront()
        assertTrue("Sesame did not settle the copy in the background.", waitUntil(CLEAR_WAIT_MS) { record.isGoneOrMarkedAsBlindCleared() })
        val settledAfter = SystemClock.elapsedRealtime() - copiedAt
        assertFalse(
            "The copied secret is still on the clipboard.",
            readClipTextFromNeutralWindow(manager) == "fictional-background-secret",
        )
        assertTrue("The copy was settled after $settledAfter ms.", settledAfter >= IN_PROCESS_CLEAR_MS)
    }

    @Test
    fun theSecretIsClearedAfterTheProcessThatCopiedItWasKilled() {
        bringTargetToFront()
        context.sendBroadcast(Intent(context, ClipboardProbeReceiver::class.java))
        assertTrue("The probe process did not copy.", waitUntil(UI_WAIT_MS) { record.exists() })
        val probe = probePid()
        assertNotNull("The probe process is not running.", probe)
        Process.killProcess(probe!!)
        assertTrue("The probe process is still running.", waitUntil(UI_WAIT_MS) { probePid() == null })
        assertTrue(
            "The alarm did not settle the copy after the process died.",
            waitUntil(CLEAR_WAIT_MS) { record.isGoneOrMarkedAsBlindCleared() },
        )
        assertFalse(
            "The copied secret is still on the clipboard.",
            readClipTextFromNeutralWindow(manager) == CLIPBOARD_PROBE_VALUE,
        )
    }

    private fun probePid(): Int? =
        context.getSystemService(ActivityManager::class.java).runningAppProcesses
            ?.firstOrNull { it.processName == context.packageName + CLIPBOARD_PROBE_PROCESS }
            ?.pid

    private fun clipText(): String? = manager.primaryClip?.getItemAt(0)?.text?.toString()

    private fun bringSesameToFront() {
        activity?.close()
        val launched = ActivityScenario.launch(MainActivity::class.java)
        activity = launched
        assertTrue(
            "Sesame did not get window focus.",
            waitUntil(UI_WAIT_MS) {
                var focused = false
                launched.onActivity { focused = it.hasWindowFocus() }
                focused
            },
        )
    }

    private fun bringTargetToFront() {
        device.wakeUp()
        val intent = context.packageManager.getLaunchIntentForPackage(TARGET_PACKAGE)
            ?: throw AssertionError("Example Login ($TARGET_PACKAGE) is not installed. Install the filltarget debug APK first.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        assertTrue(
            "Example Login did not come to the front.",
            device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "username")), UI_WAIT_MS),
        )
    }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        return condition()
    }
}
