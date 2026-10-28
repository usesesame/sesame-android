package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveClipboardTest {
    private class FakePort : ClipboardPort {
        var text: String? = null
        var token: String? = null
        var clears = 0

        override fun put(text: String, token: String) {
            this.text = text
            this.token = token
        }

        override fun holds(token: String) = this.token == token && text != null

        override fun clear() {
            clears += 1
            text = null
            token = null
        }

        fun anotherAppCopies(value: String) {
            text = value
            token = null
        }
    }

    private class FakeScheduler : IdleScheduler {
        private class Entry(val dueAt: Long, val action: () -> Unit)

        var now = 0L
        var cancels = 0
        private val entries = mutableListOf<Entry>()

        override fun postDelayed(delayMs: Long, action: () -> Unit) {
            entries.add(Entry(now + delayMs, action))
        }

        override fun cancel() {
            cancels += 1
            entries.clear()
        }

        fun advance(ms: Long) {
            now += ms
            val due = entries.filter { it.dueAt <= now }
            entries.removeAll(due.toSet())
            due.forEach { it.action() }
        }

        fun pending() = entries.size
    }

    private val port = FakePort()
    private val scheduler = FakeScheduler()
    private var tokens = 0
    private val clipboard = SensitiveClipboard(port, scheduler, { "token-${tokens++}" })

    @Test
    fun theDefaultClearTimeIsThirtySecondsLikeTheDesktop() {
        assertEquals(30_000L, CLIPBOARD_CLEAR_MS)
    }

    @Test
    fun copyPutsTheTextOnTheClipboardWithAToken() {
        clipboard.copy("fictional-otter-meadow-42")
        assertEquals("fictional-otter-meadow-42", port.text)
        assertEquals("token-0", port.token)
        assertEquals(1, scheduler.pending())
    }

    @Test
    fun clipboardIsClearedAfterTheClearTime() {
        clipboard.copy("fictional-secret")
        scheduler.advance(CLIPBOARD_CLEAR_MS - 1)
        assertEquals("fictional-secret", port.text)
        assertEquals(0, port.clears)
        scheduler.advance(1)
        assertNull(port.text)
        assertEquals(1, port.clears)
    }

    @Test
    fun clipboardIsLeftAloneWhenAnotherAppCopiedSince() {
        clipboard.copy("fictional-secret")
        port.anotherAppCopies("something else")
        scheduler.advance(CLIPBOARD_CLEAR_MS)
        assertEquals("something else", port.text)
        assertEquals(0, port.clears)
    }

    @Test
    fun clipboardIsLeftAloneWhenItWasAlreadyEmptied() {
        clipboard.copy("fictional-secret")
        port.clear()
        val clearsBefore = port.clears
        scheduler.advance(CLIPBOARD_CLEAR_MS)
        assertEquals(clearsBefore, port.clears)
    }

    @Test
    fun aSecondCopyRestartsTheTimer() {
        clipboard.copy("first")
        scheduler.advance(20_000)
        clipboard.copy("second")
        assertEquals(1, scheduler.pending())
        scheduler.advance(20_000)
        assertEquals("second", port.text)
        assertEquals(0, port.clears)
        scheduler.advance(10_000)
        assertNull(port.text)
        assertEquals(1, port.clears)
    }

    @Test
    fun anOldTimerNeverClearsANewerCopy() {
        clipboard.copy("first")
        val firstToken = port.token
        clipboard.copy("second")
        assertFalse(firstToken == port.token)
        scheduler.advance(CLIPBOARD_CLEAR_MS)
        assertEquals(1, port.clears)
    }

    @Test
    fun aCustomClearTimeIsUsed() {
        val quick = SensitiveClipboard(port, scheduler, { "quick" }, clearAfterMs = 5_000)
        quick.copy("fictional-secret")
        scheduler.advance(4_999)
        assertTrue(port.text != null)
        scheduler.advance(1)
        assertNull(port.text)
    }
}
