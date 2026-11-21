package app.usesesame.android.ui

import app.usesesame.android.clipboard.ClipboardPort
import app.usesesame.android.clipboard.ClipReading
import app.usesesame.android.clipboard.testClipboard
import app.usesesame.android.session.IDLE_TIMEOUT_MS
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.CodeSummary
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class CopiedPort : ClipboardPort {
    val copied = mutableListOf<String>()

    override fun put(text: String, token: String) {
        copied.add(text)
    }

    override fun read() = ClipReading.Readable(null)

    override fun clear() = Unit

    override fun watch(onChange: () -> Unit) = Unit
}

class CodesViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val port = CopiedPort()
    private val clipboard = testClipboard(port)
    private var now = 1_000L
    private val sessions = SessionHolder(engine, { now }, NoIdleScheduler())
    private lateinit var model: CodesViewModel

    @Before
    fun setUp() {
        engine.codeList = listOf(
            CodeSummary("a", "Anchor bank", "anchor.otter"),
            CodeSummary("b", "Harbor mail", "river.otter"),
        )
        engine.currentCodes = mapOf(
            "a" to CurrentCode("111111", 20, 30),
            "b" to CurrentCode("222222", 20, 30),
        )
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = CodesViewModel(sessions, scheduler, clipboard)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun rows() = (model.content as CodesContent.Loaded).rows

    @Test
    fun showingTheTabListsTheCodesOffTheCallingThreadWithTheirCurrentCode() {
        model.onShown()
        assertTrue(model.content is CodesContent.Loading)
        assertEquals(0, session().codesCalls)
        scheduler.settle()
        assertEquals(listOf("Anchor bank", "Harbor mail"), rows().map { it.title })
        assertEquals(listOf("111111", "222222"), rows().map { it.current?.code })
    }

    @Test
    fun theCodesRefreshOnceASecondAndTheListIsReadOnlyOnce() {
        model.onShown()
        scheduler.settle()
        session().currentCodes = mapOf(
            "a" to CurrentCode("333333", 19, 30),
            "b" to CurrentCode("444444", 19, 30),
        )
        scheduler.advance(CODE_REFRESH_MS - 1)
        scheduler.settle()
        assertEquals("111111", rows()[0].current?.code)
        scheduler.advance(1)
        scheduler.settle()
        assertEquals(listOf("333333", "444444"), rows().map { it.current?.code })
        assertEquals(listOf(19, 19), rows().map { it.current?.secondsLeft })
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertEquals(1, session().codesCalls)
        assertEquals(6, session().currentCodeCalls.size)
    }

    @Test
    fun leavingTheTabStopsTheTickAndDropsEveryCode() {
        model.onShown()
        scheduler.settle()
        model.onLeft()
        assertTrue(model.content is CodesContent.Loading)
        assertEquals(0, scheduler.pendingDelayed())
        val calls = session().currentCodeCalls.size
        scheduler.advance(5 * CODE_REFRESH_MS)
        scheduler.settle()
        assertEquals(calls, session().currentCodeCalls.size)
    }

    @Test
    fun showingTheTabAgainReadsTheListAgain() {
        model.onShown()
        scheduler.settle()
        model.onLeft()
        model.onShown()
        scheduler.settle()
        assertEquals(2, session().codesCalls)
        assertEquals(2, rows().size)
    }

    @Test
    fun lockDropsEveryCodeAndTheNotice() {
        model.onShown()
        scheduler.settle()
        model.copy(rows()[0])
        sessions.lock()
        assertTrue(model.content is CodesContent.Loading)
        assertNull(model.notice)
    }

    @Test
    fun aResultThatArrivesAfterLockIsDiscarded() {
        scheduler.deferMain = true
        model.onShown()
        scheduler.runBackground()
        sessions.lock()
        scheduler.runMain()
        assertTrue(model.content is CodesContent.Loading)
    }

    @Test
    fun aLoginWhoseSeedStopsWorkingKeepsItsRowWithoutACode() {
        model.onShown()
        scheduler.settle()
        session().currentCodes = mapOf("b" to CurrentCode("222222", 18, 30))
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertNull(rows()[0].current)
        assertEquals("222222", rows()[1].current?.code)
    }

    @Test
    fun copyingACodeUsesTheClipboard() {
        model.onShown()
        scheduler.settle()
        model.copy(rows()[1])
        assertEquals(listOf("222222"), port.copied)
        assertEquals(Copy.copied(Copy.VERIFICATION_CODE), model.notice)
    }

    @Test
    fun theTickDoesNotKeepAnIdleVaultOpen() {
        model.onShown()
        scheduler.settle()
        now += IDLE_TIMEOUT_MS - 500
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertTrue(sessions.isUnlocked())
        now += 500
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertFalse(sessions.isUnlocked())
        assertTrue(session().locked)
    }

    @Test
    fun theFilterMatchesTheTitleAndSubtitleAndLeavesTheCodesAlone() {
        val rows = listOf(
            CodeRow("a", "Anchor bank", "anchor.otter", CurrentCode("111111", 20, 30)),
            CodeRow("b", "Harbor mail", "river.otter", CurrentCode("222222", 20, 30)),
        )
        assertEquals(listOf("Anchor bank"), filterCodeRows(rows, "ANCHOR").map { it.title })
        assertEquals(listOf("Harbor mail"), filterCodeRows(rows, "RIVER").map { it.title })
        assertEquals(rows, filterCodeRows(rows, "   "))
        assertTrue(filterCodeRows(rows, "missing").isEmpty())
        assertEquals(listOf("111111", "222222"), filterCodeRows(rows, "").map { it.current?.code })
    }

    @Test
    fun releaseStopsTheTickAndShutsTheSchedulerDown() {
        model.onShown()
        scheduler.settle()
        model.release()
        assertEquals(0, scheduler.pendingDelayed())
        assertEquals(1, scheduler.shutdowns)
    }
}
