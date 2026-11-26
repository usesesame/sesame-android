package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveClipboardTest {
    private class FakePort : ClipboardPort {
        var text: String? = null
        var token: String? = null
        var clears = 0
        var reads = 0
        var focused = true
        private val listeners = mutableListOf<() -> Unit>()

        override fun put(text: String, token: String) {
            this.text = text
            this.token = token
            if (focused) listeners.forEach { it() }
        }

        override fun read(): ClipReading {
            reads += 1
            return if (!focused || text == null) ClipReading.Unreadable else ClipReading.Readable(token)
        }

        override fun clear() {
            clears += 1
            text = null
            token = null
        }

        override fun watch(onChange: () -> Unit) {
            listeners.add(onChange)
        }

        fun anotherAppCopies(value: String) {
            text = value
            token = null
            if (focused) listeners.forEach { it() }
        }
    }

    private class FakeScheduler(private val clock: Clock) : IdleScheduler {
        private class Entry(val dueAt: Long, val action: () -> Unit)

        var cancels = 0
        private val entries = mutableListOf<Entry>()

        override fun postDelayed(delayMs: Long, action: () -> Unit) {
            entries.add(Entry(clock.now + delayMs, action))
        }

        override fun cancel() {
            cancels += 1
            entries.clear()
        }

        fun runDue() {
            val due = entries.filter { it.dueAt <= clock.now }
            entries.removeAll(due.toSet())
            due.forEach { it.action() }
        }

        fun pending() = entries.size

        fun nextDue() = entries.minOfOrNull { it.dueAt }
    }

    private class Clock {
        var now = 10_000L
    }

    private val clock = Clock()
    private val port = FakePort()
    private val scheduler = FakeScheduler(clock)
    private val store = MemoryClipStore()
    private val alarm = RecordingAlarm()
    private var boot = 7L
    private var tokens = 0
    private val clipboard = clipboard(scheduler)

    private fun clipboard(timer: IdleScheduler, clearAfterMs: Long = CLIPBOARD_CLEAR_MS) = testClipboard(
        port = port,
        scheduler = timer,
        newToken = { "token-${tokens++}" },
        store = store,
        alarm = alarm,
        clock = { clock.now },
        boot = { boot },
        clearAfterMs = clearAfterMs,
    )

    private fun advance(ms: Long) {
        clock.now += ms
        scheduler.runDue()
    }

    @Test
    fun theDefaultClearTimeIsThirtySecondsLikeTheDesktop() {
        assertEquals(30_000L, CLIPBOARD_CLEAR_MS)
        assertEquals(600_000L, LATE_CLEAR_LIMIT_MS)
    }

    @Test
    fun copyRemembersTheCopyWithoutTheSecretAndArmsBothTimers() {
        clipboard.copy("fictional-otter-meadow-42")
        assertEquals("fictional-otter-meadow-42", port.text)
        assertEquals("token-0", port.token)
        assertEquals(PendingClip("token-0", 40_000L, 7L), store.clip)
        assertEquals(1, scheduler.pending())
        assertEquals(40_000L, scheduler.nextDue())
        assertEquals(40_000L, alarm.scheduledAt)
    }

    @Test
    fun ourClipIsClearedAfterTheClearTimeWhileSesameIsInFront() {
        clipboard.copy("fictional-secret")
        advance(CLIPBOARD_CLEAR_MS - 1)
        assertEquals("fictional-secret", port.text)
        assertEquals(0, port.clears)
        advance(1)
        assertNull(port.text)
        assertEquals(1, port.clears)
        assertNull(store.clip)
        assertNull(alarm.scheduledAt)
    }

    @Test
    fun theClipIsClearedAfterTheClearTimeWhenSesameCannotReadIt() {
        clipboard.copy("fictional-secret")
        port.focused = false
        advance(CLIPBOARD_CLEAR_MS)
        assertNull(port.text)
        assertEquals(1, port.clears)
        assertNotNull(store.clip)
        assertEquals(340_000L, alarm.scheduledAt)
    }

    @Test
    fun aCopyFromAnotherAppThatSesameCanSeeIsLeftAlone() {
        clipboard.copy("fictional-secret")
        port.focused = false
        port.anotherAppCopies("something else")
        port.focused = true
        advance(CLIPBOARD_CLEAR_MS)
        assertEquals("something else", port.text)
        assertEquals(0, port.clears)
        assertNull(store.clip)
        assertNull(alarm.scheduledAt)
    }

    @Test
    fun aCopyFromAnotherAppNoticedWhileInFrontIsLeftAloneAfterSesameLeaves() {
        clipboard.copy("fictional-secret")
        port.anotherAppCopies("something else")
        assertNull(store.clip)
        assertEquals(0, scheduler.pending())
        port.focused = false
        advance(CLIPBOARD_CLEAR_MS)
        clipboard.settle()
        assertEquals("something else", port.text)
        assertEquals(0, port.clears)
    }

    @Test
    fun aLaterCopyFromAnotherAppIsClearedWhenSesameCouldNotSeeIt() {
        clipboard.copy("fictional-secret")
        port.focused = false
        advance(10_000)
        port.anotherAppCopies("copied later in another app")
        advance(CLIPBOARD_CLEAR_MS - 10_000)
        assertNull(port.text)
        assertEquals(1, port.clears)
    }

    @Test
    fun anAlreadyEmptiedClipboardOnlyGetsAnotherClearThatChangesNothing() {
        clipboard.copy("fictional-secret")
        port.clear()
        advance(CLIPBOARD_CLEAR_MS)
        assertNull(port.text)
        assertEquals(2, port.clears)
        assertNotNull(store.clip)
    }

    @Test
    fun aSecondCopyRestartsTheTimer() {
        clipboard.copy("first")
        advance(20_000)
        clipboard.copy("second")
        assertEquals(1, scheduler.pending())
        assertEquals(PendingClip("token-1", 60_000L, 7L), store.clip)
        advance(20_000)
        assertEquals("second", port.text)
        assertEquals(0, port.clears)
        advance(10_000)
        assertNull(port.text)
        assertEquals(1, port.clears)
    }

    @Test
    fun anOldTimerNeverClearsANewerCopy() {
        clipboard.copy("first")
        val firstToken = port.token
        clipboard.copy("second")
        assertFalse(firstToken == port.token)
        advance(CLIPBOARD_CLEAR_MS)
        assertEquals(1, port.clears)
    }

    @Test
    fun theAlarmClearsTheClipWhenTheProcessThatCopiedIsGone() {
        clipboard.copy("fictional-secret")
        port.focused = false
        val afterRestart = clipboard(NoTimer)
        clock.now += 5_000
        afterRestart.settle()
        assertEquals("fictional-secret", port.text)
        assertEquals(40_000L, alarm.scheduledAt)
        clock.now += CLIPBOARD_CLEAR_MS
        afterRestart.settle()
        assertNull(port.text)
        assertNotNull(store.clip)
        assertEquals(345_000L, alarm.scheduledAt)
    }

    @Test
    fun startingBeforeTheDeadlineArmsTheRemainingTime() {
        clipboard.copy("fictional-secret")
        port.focused = false
        val restartedTimer = FakeScheduler(clock)
        val afterRestart = clipboard(restartedTimer)
        clock.now += 12_000
        afterRestart.settle()
        assertEquals(40_000L, restartedTimer.nextDue())
        assertEquals(40_000L, alarm.scheduledAt)
        assertEquals(0, port.clears)
    }

    @Test
    fun comingToTheFrontAfterTheDeadlineClearsOurClipEvenWhenLate() {
        clipboard.copy("fictional-secret")
        port.focused = false
        clock.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        val afterRestart = clipboard(NoTimer)
        afterRestart.settle()
        assertEquals("fictional-secret", port.text)
        port.focused = true
        afterRestart.settle()
        assertNull(port.text)
        assertNull(store.clip)
    }

    @Test
    fun aLateTimerWhileUnreadableDoesNotClearAndArmsAnotherCheck() {
        clipboard.copy("fictional-secret")
        port.focused = false
        clock.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 1
        scheduler.runDue()
        assertEquals("fictional-secret", port.text)
        assertEquals(0, port.clears)
        assertNotNull(store.clip)
        assertEquals(clock.now + CLIPBOARD_RETRY_MS, alarm.scheduledAt)
        assertEquals(1, scheduler.pending())
    }

    @Test
    fun aProcessStartedLongAfterTheDeadlineArmsAnotherCheckAndTheNextWindowClearsTheCopy() {
        clipboard.copy("fictional-secret")
        port.focused = false
        clock.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS + 60_000
        val afterRestart = clipboard(NoTimer)
        afterRestart.settle()
        assertEquals("fictional-secret", port.text)
        assertEquals(clock.now + CLIPBOARD_RETRY_MS, alarm.scheduledAt)
        port.focused = true
        afterRestart.settle(windowFocused = true)
        assertNull(port.text)
        assertNull(store.clip)
        assertNull(alarm.scheduledAt)
    }

    @Test
    fun aRecordKeptPastTheLateLimitIsClearedOnceMoreAndForgottenOnlyAfterItsLifetime() {
        clipboard.copy("fictional-secret")
        port.focused = false
        clock.now = 40_000L + CLIPBOARD_RECORD_LIFETIME_MS
        clipboard.settle()
        assertNotNull(store.clip)
        assertEquals("fictional-secret", port.text)
        clock.now += 1
        clipboard.settle(scheduled = true)
        assertNull(port.text)
        assertNull(store.clip)
        assertNull(alarm.scheduledAt)
    }

    @Test
    fun aTimerExactlyAtTheLateLimitStillClears() {
        clipboard.copy("fictional-secret")
        port.focused = false
        clock.now += CLIPBOARD_CLEAR_MS + LATE_CLEAR_LIMIT_MS
        scheduler.runDue()
        assertNull(port.text)
    }

    @Test
    fun aRecordFromAnEarlierBootIsForgottenWithoutClearing() {
        clipboard.copy("fictional-secret")
        port.focused = false
        boot = 8L
        clock.now = 100L
        clipboard.settle()
        assertEquals(0, port.clears)
        assertNull(store.clip)
        assertNull(alarm.scheduledAt)
    }

    @Test
    fun aDeadlineFurtherAwayThanTheClearTimeIsForgottenWithoutClearing() {
        store.save(PendingClip("token-x", clock.now + CLIPBOARD_CLEAR_MS + 1, boot))
        port.focused = false
        clipboard.settle()
        assertEquals(0, port.clears)
        assertNull(store.clip)
    }

    @Test
    fun theCopyIsStillClearedWhenTheRecordCannotBeSaved() {
        store.saveFails = true
        clipboard.copy("fictional-secret")
        assertNull(store.clip)
        port.focused = false
        advance(CLIPBOARD_CLEAR_MS)
        assertNull(port.text)
        assertEquals(1, port.clears)
    }

    @Test
    fun aShorterClearTimeStillHonoursARecordWithTheLongestClearTime() {
        clipboard.copy("fictional-secret")
        port.focused = false
        val quick = clipboard(NoTimer, clearAfterMs = 300)
        quick.settle()
        assertEquals(PendingClip("token-0", 40_000L, 7L), store.clip)
        assertEquals("fictional-secret", port.text)
        clock.now += CLIPBOARD_CLEAR_MS
        quick.settle()
        assertNull(port.text)
    }

    @Test
    fun aClearTimeLongerThanTheLimitOrNegativeIsRejected() {
        for (delay in listOf(CLIPBOARD_CLEAR_MS + 1, -1L)) {
            try {
                clipboard(scheduler, clearAfterMs = delay)
                throw AssertionError("accepted $delay")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test
    fun settlingWithNothingPendingNeitherReadsNorClears() {
        clipboard.settle()
        assertEquals(0, port.reads)
        assertEquals(0, port.clears)
        assertEquals(0, alarm.schedules)
    }

    @Test
    fun aCustomClearTimeIsUsed() {
        val quick = clipboard(scheduler, clearAfterMs = 5_000)
        quick.copy("fictional-secret")
        advance(4_999)
        assertTrue(port.text != null)
        advance(1)
        assertNull(port.text)
    }

    @Test
    fun theRuleCoversEveryBranch() {
        val pending = PendingClip("ours", 1_000L, 3L)
        val ours = { ClipReading.Readable("ours") }
        val other = { ClipReading.Readable(null) }
        val unreadable = { ClipReading.Unreadable }
        val limit = 1_000L + LATE_CLEAR_LIMIT_MS
        fun decide(clip: PendingClip?, now: Long, boot: Long = 3L, scheduled: Boolean = false, read: () -> ClipReading) =
            ClipClearRule.decide(clip, now, boot, scheduled, read)

        assertEquals(ClipStep.Nothing, decide(null, 0L) { throw AssertionError("read") })
        assertEquals(ClipStep.Forget, decide(pending, 0L, boot = 4L) { throw AssertionError("read") })
        assertEquals(ClipStep.Clear, decide(pending, 1_000L, boot = -1L, read = ours))
        assertEquals(ClipStep.Clear, decide(PendingClip("ours", 1_000L, -1L), 1_000L, read = ours))
        assertEquals(ClipStep.Forget, decide(PendingClip("ours", 40_001L, 3L), 10_000L, read = ours))
        assertEquals(ClipStep.Arm(1_000L), decide(PendingClip("ours", 1_000L, 3L), -29_000L, read = ours))
        assertEquals(ClipStep.Arm(1_000L), decide(pending, 999L, read = ours))
        assertEquals(ClipStep.Clear, decide(pending, 1_000L, read = ours))
        assertEquals(ClipStep.Clear, decide(pending, limit + 60_000L, read = ours))
        assertEquals(ClipStep.Forget, decide(pending, 999L, read = other))
        assertEquals(ClipStep.Forget, decide(pending, 5_000L) { ClipReading.Readable("older") })
        assertEquals(ClipStep.Arm(1_000L), decide(pending, 999L, read = unreadable))
        assertEquals(ClipStep.BlindClear, decide(pending, 1_000L, read = unreadable))
        assertEquals(ClipStep.BlindClear, decide(pending, limit, read = unreadable))
        assertEquals(ClipStep.Arm(limit + 1 + 300_000L), decide(pending, limit + 1, read = unreadable))
        assertEquals(ClipStep.Arm(3_901_000L), decide(pending, 3_601_000L, read = unreadable))
        assertEquals(ClipStep.Clear, decide(pending, 3_601_001L, scheduled = true, read = unreadable))
        assertEquals(ClipStep.Arm(3_901_001L), decide(pending, 3_601_001L, read = unreadable))
        assertEquals(ClipStep.Clear, decide(pending, 7_201_000L, scheduled = true, read = unreadable))
        assertEquals(ClipStep.Nothing, decide(pending, 7_201_001L, scheduled = true, read = unreadable))
        assertEquals(ClipStep.Nothing, decide(pending, 7_201_001L, read = unreadable))
        val cleared = PendingClip("ours", 1_000L, 3L, blindCleared = true)
        assertEquals(ClipStep.Arm(1_000L), decide(cleared, 999L, read = unreadable))
        assertEquals(ClipStep.Arm(301_000L), decide(cleared, 1_000L, read = unreadable))
        assertEquals(ClipStep.Arm(3_901_000L), decide(cleared, 3_601_000L, read = unreadable))
        assertEquals(ClipStep.Forget, decide(cleared, 3_601_001L, read = unreadable))
        assertEquals(ClipStep.Clear, decide(cleared, 5_000L, read = ours))
        assertEquals(ClipStep.Forget, decide(cleared, 5_000L, read = other))
    }

    private object NoTimer : IdleScheduler {
        override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
        override fun cancel() = Unit
    }
}
