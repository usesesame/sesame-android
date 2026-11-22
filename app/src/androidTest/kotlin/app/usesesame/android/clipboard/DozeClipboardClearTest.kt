package app.usesesame.android.clipboard

import android.app.ActivityManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val SETTLE_WAIT_MS = 60_000L
private const val IDLE_WAIT_MS = 11L * 60 * 1000
private const val UI_WAIT_MS = 10_000L
private const val POLL_MS = 100L

@RunWith(AndroidJUnit4::class)
class DozeClipboardClearTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val record = pendingClipFile(context)

    @Before
    fun setUp() {
        check(context.packageName == "app.usesesame.passwords.journey")
        manager.clearPrimaryClip()
        record.delete()
    }

    @After
    fun tearDown() {
        shell("dumpsys deviceidle unforce")
        shell("dumpsys battery reset")
        manager.clearPrimaryClip()
        record.delete()
    }

    @Test
    fun theBootCountIsReadableOnThisDevice() {
        val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
        assertTrue("The boot count reads as $boot, so the reboot check compares -1 with -1.", boot > 0)
    }

    @Test
    fun aSecondAlarmInDeepIdleSettlesTheCopyWithinTheLateLimit() {
        copyInProbeProcessAndKillIt()
        assertTrue(
            "The first alarm did not settle the copy.",
            waitUntil(SETTLE_WAIT_MS) { record.isGoneOrMarkedAsBlindCleared() },
        )
        manager.clearPrimaryClip()
        record.delete()

        shell("dumpsys battery unplug")
        shell("dumpsys deviceidle enable deep")
        copyInProbeProcessAndKillIt()
        val copiedAt = SystemClock.elapsedRealtime()
        shell("dumpsys deviceidle force-idle")
        val state = shell("dumpsys deviceidle get deep").trim()
        assertTrue("The device did not enter deep idle. It reports: $state", state.contains("IDLE"))

        val settled = waitUntil(IDLE_WAIT_MS) { record.isGoneOrMarkedAsBlindCleared() }
        val after = SystemClock.elapsedRealtime() - copiedAt
        assertTrue(
            "The alarm did not settle the copy in deep idle after $after ms. " +
                "The secret stays on the clipboard until Sesame is in front.",
            settled && after <= CLIPBOARD_PROBE_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 10_000L,
        )
        shell("dumpsys deviceidle unforce")
        shell("dumpsys battery reset")
        assertFalse(
            "The record says the clear ran, but the secret is still on the clipboard.",
            readClipTextFromNeutralWindow(manager) == CLIPBOARD_PROBE_VALUE,
        )
    }

    private fun copyInProbeProcessAndKillIt() {
        context.sendBroadcast(Intent(context, ClipboardProbeReceiver::class.java))
        assertTrue("The probe process did not copy.", waitUntil(UI_WAIT_MS) { record.exists() })
        val pid = probePid()
        assertNotNull("The probe process is not running.", pid)
        Process.killProcess(pid!!)
        assertTrue("The probe process is still running.", waitUntil(UI_WAIT_MS) { probePid() == null })
    }

    private fun probePid(): Int? =
        context.getSystemService(ActivityManager::class.java).runningAppProcesses
            ?.firstOrNull { it.processName == context.packageName + CLIPBOARD_PROBE_PROCESS }
            ?.pid

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .use { String(it.readBytes()) }

    private fun waitUntil(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        return condition()
    }
}
