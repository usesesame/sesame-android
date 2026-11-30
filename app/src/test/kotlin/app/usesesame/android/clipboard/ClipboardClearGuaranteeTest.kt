package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardClearGuaranteeTest {
    private class ProbePort : ClipboardPort {
        var text: String? = null
        var token: String? = null
        var focused = true
        var denyRead = false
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
            if (!focused || denyRead || text == null) ClipReading.Unreadable else ClipReading.Readable(token)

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
    fun anAlarmLaterThanTheBlindClearLimitLeavesTheRecordAndArmsAnotherCheck() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        rig.clipboard.settle()
        assertEquals("fictional-secret", rig.port.text)
        assertNotNull(rig.store.clip)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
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
    fun aFailedPutKeepsTheRecordOfTheEarlierCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-first-secret")
        rig.port.failNextPut = true
        try {
            rig.clipboard.copy("fictional-second-secret")
        } catch (_: IllegalStateException) {
        }
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertNull("The first secret is still on the clipboard and its record is gone.", rig.port.text)
    }

    @Test
    fun anAlarmThatCannotBeSetKeepsTheRecordAndTheAlarmOfTheEarlierCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-first-secret")
        rig.alarm.failNextSchedule = true
        val failure = runCatching { rig.clipboard.copy("fictional-second-secret") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertEquals("fictional-first-secret", rig.port.text)
        assertEquals(PendingClip("token-0", 40_000L, 7L), rig.store.clip)
        assertEquals(40_000L, rig.alarm.scheduledAt)
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun anAlarmThatCannotBeSetWithNoEarlierCopyLeavesNoRecordAndNoClip() {
        val rig = Rig()
        rig.alarm.failNextSchedule = true
        val failure = runCatching { rig.clipboard.copy("fictional-secret") }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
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
    fun aBlindClearTheSystemIgnoredIsRetriedWhenSesameCanReadTheClipboard() {
        val rig = Rig()
        rig.port.ignoreClearWhileUnfocused = true
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.port.focused = true
        rig.clipboard.settle()
        assertNull("The blind clear changed nothing, the record is gone, and the secret stays.", rig.port.text)
    }

    @Test
    fun aBlindClearOnlyHappensBetweenTheDeadlineAndTheLateLimit() {
        fun anotherAppsCopyIsClearedAfter(ms: Long): Boolean {
            val rig = Rig()
            rig.clipboard.copy("fictional-secret")
            rig.port.focused = false
            rig.port.anotherAppCopies("fictional-other-app-text")
            rig.now += ms
            rig.clipboard.settle()
            return rig.port.text == null
        }
        assertFalse(anotherAppsCopyIsClearedAfter(CLIPBOARD_CLEAR_MS - 1))
        assertTrue(anotherAppsCopyIsClearedAfter(CLIPBOARD_CLEAR_MS))
        assertTrue(anotherAppsCopyIsClearedAfter(CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS))
        assertFalse(anotherAppsCopyIsClearedAfter(CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1))
    }

    @Test
    fun aCopyFromAnotherAppThatSesameCanReadIsNeverCleared() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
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
    fun aFailedPutRestoresTheRecordAndTheAlarmOfTheEarlierCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-first-secret")
        rig.now += 5_000
        rig.port.failNextPut = true
        try {
            rig.clipboard.copy("fictional-second-secret")
            throw AssertionError("The failure was swallowed.")
        } catch (_: IllegalStateException) {
        }
        assertEquals(PendingClip("token-0", 40_000L, 7L), rig.store.clip)
        assertEquals(40_000L, rig.alarm.scheduledAt)
        assertEquals("fictional-first-secret", rig.port.text)
    }

    @Test
    fun aFailedPutWithNoEarlierCopyLeavesNoRecordAndNoAlarm() {
        val rig = Rig()
        rig.port.failNextPut = true
        try {
            rig.clipboard.copy("fictional-secret")
            throw AssertionError("The failure was swallowed.")
        } catch (_: IllegalStateException) {
        }
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
        assertNull(rig.port.text)
    }

    @Test
    fun theRecordIsSavedBeforeTheSecretReachesTheClipboard() {
        val rig = Rig()
        var savedWhenPut: PendingClip? = null
        rig.port.beforePut = { savedWhenPut = rig.store.clip }
        rig.clipboard.copy("fictional-secret")
        assertEquals(PendingClip("token-0", 40_000L, 7L), savedWhenPut)
    }

    @Test
    fun aBlindClearKeepsAMarkedRecordAndArmsTheNextCheck() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        assertNull(rig.port.text)
        assertEquals(PendingClip("token-0", 40_000L, 7L, true), rig.store.clip)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
    }

    @Test
    fun aWindowInFrontThatSeesAnEmptyClipboardConfirmsTheBlindClear() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.port.focused = true
        rig.clipboard.settle(windowFocused = true)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
    }

    @Test
    fun aFocusEventThatReadsNothingBeforeTheDeadlineKeepsTheRecordAndTheTimer() {
        val rig = Rig()
        rig.port.denyRead = true
        rig.clipboard.copy("fictional-secret")
        rig.now += 10_000
        rig.clipboard.settle(windowFocused = true)
        assertEquals(PendingClip("token-0", 40_000L, 7L), rig.store.clip)
        assertEquals(40_000L, rig.alarm.scheduledAt)
        rig.now += CLIPBOARD_CLEAR_MS - 10_000
        rig.clipboard.settle()
        assertNull(rig.port.text)
    }

    @Test
    fun aFocusEventThatReadsNothingAfterTheDeadlineStillClearsTheSecret() {
        val rig = Rig()
        rig.port.denyRead = true
        rig.clipboard.copy("fictional-secret")
        rig.now += CLIPBOARD_CLEAR_MS + 1_000
        rig.clipboard.settle(windowFocused = true)
        assertNull(rig.port.text)
        assertEquals(PendingClip("token-0", 40_000L, 7L, true), rig.store.clip)
    }

    @Test
    fun aFocusEventOnAnEmptyClipboardKeepsAnUnmarkedRecordUntilItsDeadline() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.clear()
        rig.now += 10_000
        rig.clipboard.settle(windowFocused = true)
        assertEquals(PendingClip("token-0", 40_000L, 7L), rig.store.clip)
        assertEquals(40_000L, rig.alarm.scheduledAt)
    }

    @Test
    fun anEmptyReadingWithoutAWindowInFrontConfirmsNothing() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.now += CLIPBOARD_RETRY_MS
        rig.clipboard.settle()
        assertEquals(PendingClip("token-0", 40_000L, 7L, true), rig.store.clip)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
    }

    @Test
    fun aBlindClearIsNeverRepeatedForTheSameRecord() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.now += CLIPBOARD_RETRY_MS
        rig.clipboard.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
    }

    @Test
    fun aCopyFromAnotherAppThatSesameReadsAfterABlindClearIsLeftAloneAndEndsTheRecord() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.port.focused = true
        rig.clipboard.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
    }

    @Test
    fun aMarkedRecordIsKeptUntilItsLifetimeEndsAndForgottenAfterIt() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS
        rig.clipboard.settle()
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.now = 40_000L + CLIPBOARD_RECORD_LIFETIME_MS
        rig.clipboard.settle()
        assertNotNull(rig.store.clip)
        assertNotNull(rig.alarm.scheduledAt)
        rig.now += 1
        rig.clipboard.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
    }

    @Test
    fun aCopyThatNoWindowEverReadsGetsOneLastBlindClearWhenItsLifetimeEnds() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        rig.clipboard.settle()
        rig.now = 40_000L + CLIPBOARD_RECORD_LIFETIME_MS
        rig.clipboard.settle()
        assertEquals("fictional-secret", rig.port.text)
        assertNotNull(rig.store.clip)
        rig.now += 1
        rig.clipboard.settle(scheduled = true)
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
    }

    @Test
    fun theLastBlindClearRemovesACopyFromAnotherAppThatSesameNeverRead() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        rig.clipboard.settle()
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.now = 40_000L + CLIPBOARD_RECORD_LIFETIME_MS + 1
        rig.clipboard.settle(scheduled = true)
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun aProcessStartDaysAfterTheCopyKeepsAnotherAppsCopyAndLetsTheFocusedWindowDecide() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += 3L * 24 * 60 * 60 * 1000
        rig.port.anotherAppCopies("fictional-copy-made-a-minute-ago")
        val restarted = SensitiveClipboard(
            rig.port, NoTimer, rig.store, rig.alarm, { rig.now }, { rig.boot }, { "restarted-token" },
        )
        restarted.settle()
        assertEquals("fictional-copy-made-a-minute-ago", rig.port.text)
        assertNotNull(rig.store.clip)
        assertTrue((rig.alarm.scheduledAt ?: 0L) <= rig.now)
        rig.port.focused = true
        restarted.settle(windowFocused = true)
        assertEquals("fictional-copy-made-a-minute-ago", rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun aProcessStartDaysAfterTheCopyStillClearsTheSecretOnceAWindowCanSeeIt() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += 3L * 24 * 60 * 60 * 1000
        val restarted = SensitiveClipboard(
            rig.port, NoTimer, rig.store, rig.alarm, { rig.now }, { rig.boot }, { "restarted-token" },
        )
        restarted.settle()
        assertEquals("fictional-secret", rig.port.text)
        rig.port.focused = true
        restarted.settle(windowFocused = true)
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun anAlarmLaterThanTheLastClearLimitKeepsTheRecordWithoutClearing() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LAST_CLEAR_LIMIT_MS + 1
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.clipboard.settle(scheduled = true)
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNotNull(rig.store.clip)
        assertTrue((rig.alarm.scheduledAt ?: 0L) <= rig.now)
    }

    @Test
    fun aProcessStartAfterTheLifetimeArmsACheckInsteadOfClearingBeforeAWindowCanRead() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + CLIPBOARD_RECORD_LIFETIME_MS + 1
        rig.port.anotherAppCopies("fictional-other-app-text")
        val restarted = SensitiveClipboard(
            rig.port, NoTimer, rig.store, rig.alarm, { rig.now }, { rig.boot }, { "restarted-token" },
        )
        restarted.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNotNull(rig.store.clip)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
        rig.port.focused = true
        restarted.settle(windowFocused = true)
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun theLastBlindClearNeverTouchesACopyFromAnotherAppThatSesameCanRead() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        rig.clipboard.settle()
        rig.port.anotherAppCopies("fictional-other-app-text")
        rig.port.focused = true
        rig.now = 40_000L + CLIPBOARD_RECORD_LIFETIME_MS + 1
        rig.clipboard.settle()
        assertEquals("fictional-other-app-text", rig.port.text)
        assertNull(rig.store.clip)
    }

    @Test
    fun aLateAlarmArmsAnotherCheckAndTheNextReadableCheckClearsTheCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        rig.clipboard.settle()
        assertEquals("fictional-secret", rig.port.text)
        assertEquals(rig.now + CLIPBOARD_RETRY_MS, rig.alarm.scheduledAt)
        rig.port.focused = true
        rig.now += CLIPBOARD_RETRY_MS
        rig.clipboard.settle()
        assertNull(rig.port.text)
        assertNull(rig.store.clip)
        assertNull(rig.alarm.scheduledAt)
    }

    @Test
    fun anAlarmThatDozeDelayedByNineMinutesStillClearsTheCopy() {
        val rig = Rig()
        rig.clipboard.copy("fictional-secret")
        rig.port.focused = false
        rig.now += CLIPBOARD_CLEAR_MS + 9L * 60 * 1000
        rig.clipboard.settle()
        assertNull(rig.port.text)
    }
}
