package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardClearGuaranteeTest {
    private class ProbePort : ClipboardPort {
        var text: String? = null
        var token: String? = null
        var focused = true
        var failNextPut = false
        var ignoreClearWhileUnfocused = false
        var beforePut: () -> Unit = {}
        private val listeners = mutableListOf<() -> Unit>()

        override fun put(text: String, token: String) {
            beforePut()
            if (failNextPut) {
                failNextPut = false
                throw IllegalStateException("The system refused the clip.")
            }
            this.text = text
            this.token = token
            if (focused) listeners.forEach { it() }
        }

        override fun read(): ClipReading =
            if (!focused || text == null) ClipReading.Unreadable else ClipReading.Readable(token)

        override fun clear() {
            if (!focused && ignoreClearWhileUnfocused) return
            text = null
            token = null
        }

        override fun watch(onChange: () -> Unit) {
            listeners.add(onChange)
        }

        fun anotherAppCopies(value: String) {
            text = value
            token = null
        }
    }

    private object NoTimer : IdleScheduler {
        override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
        override fun cancel() = Unit
    }

    private class Rig {
        val port = ProbePort()
        val store = MemoryClipStore()
        val alarm = RecordingAlarm()
        var now = 10_000L
        var boot = 7L
        var bootReads = 0
        private var tokens = 0
        val clipboard = SensitiveClipboard(
            port = port,
            scheduler = NoTimer,
            store = store,
            alarm = alarm,
            clock = { now },
            boot = {
                bootReads += 1
                boot
            },
            newToken = { "token-${tokens++}" },
        )
    }

    @Test
    fun aBootCountThatCannotBeReadAtSettleNeverMakesSesameForgetTheCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.boot = -1L
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertNull(
            "The record was forgotten because the boot count read as -1, and the secret is still on the clipboard.",
            rig.port.text,
        )
    }

    @Test
    fun theAlarmIsArmedBeforeTheSecretReachesTheClipboard() {
        val rig = Rig()
        var armedWhenPut = false
        rig.port.beforePut = { armedWhenPut = rig.alarm.scheduledAt != null }
        rig.clipboard.copy("fictional-secret")
        assertTrue("The secret was put on the clipboard before any alarm existed.", armedWhenPut)
    }

    @Test
    fun aBootCountThatFailedAtCopyTimeNeverMakesSesameForgetTheCopyLater() {
        val rig = Rig()
        rig.boot = -1L
        rig.clipboard.copy("fictional-secret")
        rig.boot = 7L
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertNull(rig.port.text)
    }

    @Test
    fun aBootCountThatReadsDifferentlyTwiceStillForgetsTheRecordWithoutClearing() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.boot = 8L
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertEquals("fictional-secret", rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun settlingWithNothingPendingNeverReadsTheBootCount() {
        val rig = Rig()
        rig.clipboard.settle()
        assertEquals(0, rig.bootReads)
    }

    @Test
    fun theRecordIsSavedBeforeTheSecretReachesTheClipboard() {
        val rig = Rig()
        var savedWhenPut: PendingClip? = null
        rig.port.beforePut = { savedWhenPut = rig.store.clip }
        rig.clipboard.copy("fictional-secret")
        assertEquals(PendingClip("token-0", 40_000L, 7L), savedWhenPut)
    }
}
