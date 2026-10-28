package app.usesesame.android.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val SHORT_CLEAR_MS = 300L
private const val WAIT_MS = 1_500L
private const val POLL_MS = 50L

@RunWith(AndroidJUnit4::class)
class SensitiveClipboardTest {
    private lateinit var context: Context
    private lateinit var manager: ClipboardManager
    private lateinit var clipboard: SensitiveClipboard

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        manager = context.getSystemService(ClipboardManager::class.java)
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            clipboard = SensitiveClipboard(context, SHORT_CLEAR_MS)
        }
        manager.clearPrimaryClip()
    }

    @After
    fun tearDown() {
        manager.clearPrimaryClip()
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
    fun theClipIsMarkedSensitiveOnAndroid13AndNewer() {
        clipboard.copy("fictional-copied-value".toByteArray())
        val extras = manager.primaryClipDescription?.extras
        assertNotNull(extras)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue(extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        }
    }

    @Test
    fun theClipIsClearedAfterTheDelayWhenItIsStillSesames() {
        clipboard.copy("fictional-copied-value".toByteArray())
        assertTrue(manager.hasPrimaryClip())
        assertTrue(waitUntil { !manager.hasPrimaryClip() })
    }

    @Test
    fun aClipThatSomethingElseCopiedInTheMeantimeIsLeftAlone() {
        clipboard.copy("fictional-copied-value".toByteArray())
        manager.setPrimaryClip(ClipData.newPlainText("other", "fictional-other-value"))
        SystemClock.sleep(SHORT_CLEAR_MS + 500)
        assertTrue(manager.hasPrimaryClip())
        assertEquals("other", manager.primaryClipDescription?.label)
    }
}
