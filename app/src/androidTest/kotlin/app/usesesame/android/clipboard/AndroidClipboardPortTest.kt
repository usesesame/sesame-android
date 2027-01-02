package app.usesesame.android.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.usesesame.android.MainActivity
import app.usesesame.android.session.HandlerIdleScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val SHORT_CLEAR_MS = 300L
private const val CLEAR_AFTER_A_SLOW_COPY_MS = 2_000L
private const val WAIT_MS = 1_500L
private const val POLL_MS = 50L

@RunWith(AndroidJUnit4::class)
class AndroidClipboardPortTest {
    private lateinit var context: Context
    private lateinit var manager: ClipboardManager
    private lateinit var clipboard: SensitiveClipboard
    private var activity: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "app.usesesame.passwords.journey")
        activity = ActivityScenario.launch(MainActivity::class.java)
        assertTrue(waitUntil {
            var focused = false
            activity?.onActivity { focused = it.hasWindowFocus() }
            focused
        })
        manager = context.getSystemService(ClipboardManager::class.java)
        clearAfter(SHORT_CLEAR_MS)
        manager.clearPrimaryClip()
    }

    @After
    fun tearDown() {
        if (::manager.isInitialized) manager.clearPrimaryClip()
        pendingClipFile(context).delete()
        activity?.close()
    }

    private fun clearAfter(delayMs: Long) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            clipboard = createSensitiveClipboard(context, HandlerIdleScheduler(), delayMs)
        }
    }

    private fun copyOnMainThread() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { clipboard.copy("fictional-copied-value") }
    }

    private fun waitUntil(condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + WAIT_MS
        while (SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(POLL_MS)
        }
        return condition()
    }

    @Test
    fun theClipIsMarkedSensitiveOnEveryVersion() {
        copyOnMainThread()
        val extras = manager.primaryClipDescription?.extras
        assertNotNull(extras)
        assertTrue(extras!!.getBoolean(SENSITIVE_EXTRA_KEY))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, SENSITIVE_EXTRA_KEY)
            assertTrue(extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        }
    }

    @Test
    fun theClipIsClearedAfterTheDelayWhenItIsStillSesames() {
        copyOnMainThread()
        assertTrue(manager.hasPrimaryClip())
        assertTrue(waitUntil { !manager.hasPrimaryClip() })
    }

    @Test
    fun aClipThatSomethingElseCopiedInTheMeantimeIsLeftAlone() {
        clearAfter(CLEAR_AFTER_A_SLOW_COPY_MS)
        copyOnMainThread()
        manager.setPrimaryClip(ClipData.newPlainText("other", "fictional-other-value"))
        SystemClock.sleep(CLEAR_AFTER_A_SLOW_COPY_MS + 500)
        assertTrue(manager.hasPrimaryClip())
        assertEquals("other", manager.primaryClipDescription?.label)
    }
}
