package app.usesesame.android.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class ManualSearchScheduler : SearchScheduler {
    private class Delayed(val dueAt: Long, val action: () -> Unit) {
        var cancelled = false
    }

    var now = 0L
        private set
    private val delayed = mutableListOf<Delayed>()
    val background = mutableListOf<() -> Unit>()
    var shutdowns = 0

    override fun postDelayed(delayMs: Long, action: () -> Unit): () -> Unit {
        val entry = Delayed(now + delayMs, action)
        delayed.add(entry)
        return { entry.cancelled = true }
    }

    override fun runInBackground(work: () -> Unit) {
        background.add(work)
    }

    override fun runOnMain(action: () -> Unit) = action()

    override fun shutdown() {
        shutdowns += 1
    }

    fun advance(ms: Long) {
        now += ms
        val due = delayed.filter { !it.cancelled && it.dueAt <= now }.sortedBy { it.dueAt }
        delayed.removeAll(due.toSet())
        due.forEach { it.action() }
    }

    fun pendingDelayed() = delayed.count { !it.cancelled }

    fun runBackground(index: Int) {
        background[index]()
    }

    fun runAllBackground() {
        while (background.isNotEmpty()) background.removeAt(0)()
    }
}

private class NoIdleScheduler : IdleScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
    override fun cancel() = Unit
}

class VaultViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualSearchScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private lateinit var model: VaultViewModel

    @Before
    fun setUp() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = VaultViewModel(sessions, scheduler)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun type(text: String) {
        model.query.setTextAndPlaceCursorAtEnd(text)
        model.queryEdited()
    }

    private fun titles(): List<String> = (model.content as VaultContent.Items).items.map { it.title }

    @Test
    fun openLoadsTheNameAndHomeOffTheCallingThread() {
        model.open()
        assertTrue(model.content is VaultContent.Loading)
        assertEquals(0, session().homeCalls)
        scheduler.runAllBackground()
        val home = model.content as VaultContent.Home
        assertEquals("Example vault", model.vaultName)
        assertEquals(listOf("Example card", "Example mail"), home.favourites.map { it.title })
        assertEquals(listOf("Example note", "Example shop"), home.recent.map { it.title })
        assertEquals(
            listOf(
                "Example card",
                "Example editor",
                "Example identity",
                "Example locker",
                "Example mail",
                "Example note",
                "Example permit",
                "Example router",
                "Example server",
                "Example shop",
            ),
            home.allItems.map { it.title },
        )
    }

    @Test
    fun recentLeavesOutFavouritesAndStopsAtFiveRows() {
        val separateEngine = FakeVaultEngine()
        separateEngine.items = (1..6).map { index ->
            ItemSummary(
                id = "recent-$index",
                kind = ItemKind.Login,
                title = "Recent $index",
                subtitle = "",
                favourite = index == 2,
                lastUsedAt = (1_000 - index).toULong(),
            )
        } + ItemSummary(
            id = "unused",
            kind = ItemKind.Login,
            title = "Unused",
            subtitle = "",
            favourite = false,
            lastUsedAt = null,
        )
        val separateSessions = SessionHolder(separateEngine, { 1_000L }, NoIdleScheduler())
        separateSessions.unlock("/vault/vault.sesame", separateEngine.correctPassword.copyOf())
        val separateModel = VaultViewModel(separateSessions, scheduler)
        separateModel.open()
        scheduler.runAllBackground()
        val home = separateModel.content as VaultContent.Home
        assertEquals(listOf("Recent 2"), home.favourites.map { it.title })
        assertEquals(
            listOf("Recent 1", "Recent 3", "Recent 4", "Recent 5", "Recent 6"),
            home.recent.map { it.title },
        )
        assertEquals(7, home.allItems.size)
    }

    @Test
    fun typingWaitsForTheDebounceBeforeSearching() {
        model.open()
        scheduler.runAllBackground()
        type("exam")
        scheduler.runAllBackground()
        assertTrue(session().searchCalls.isEmpty())
        scheduler.advance(SEARCH_DEBOUNCE_MS - 1)
        scheduler.runAllBackground()
        assertTrue(session().searchCalls.isEmpty())
        scheduler.advance(1)
        assertTrue(session().searchCalls.isEmpty())
        scheduler.runAllBackground()
        assertEquals(listOf(Triple("exam", null, SEARCH_LIMIT)), session().searchCalls)
        assertEquals(SEARCH_DEBOUNCE_MS, 150L)
        assertEquals(200, SEARCH_LIMIT)
    }

    @Test
    fun eachKeystrokeRestartsTheDebounce() {
        type("e")
        scheduler.advance(100)
        type("ex")
        scheduler.advance(100)
        type("exa")
        assertEquals(1, scheduler.pendingDelayed())
        scheduler.advance(149)
        scheduler.runAllBackground()
        assertTrue(session().searchCalls.isEmpty())
        scheduler.advance(1)
        scheduler.runAllBackground()
        assertEquals(listOf("exa"), session().searchCalls.map { it.first })
    }

    @Test
    fun anOlderSearchFinishingLateDoesNotReplaceTheNewestResults() {
        type("shop")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        type("mail")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        assertEquals(2, scheduler.background.size)
        scheduler.runBackground(1)
        assertEquals(listOf("Example mail"), titles())
        scheduler.runBackground(0)
        assertEquals(listOf("Example mail"), titles())
        assertEquals(listOf("mail"), session().searchCalls.map { it.first })
    }

    @Test
    fun aResultThatArrivesDuringTheNextDebounceIsDropped() {
        type("shop")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        type("shop x")
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Loading)
        assertTrue(session().searchCalls.isEmpty())
    }

    @Test
    fun anEmptyQueryShowsHomeAgain() {
        model.open()
        scheduler.runAllBackground()
        type("shop")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        scheduler.runAllBackground()
        assertEquals(listOf("Example shop"), titles())
        type("   ")
        assertEquals(0, scheduler.pendingDelayed())
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Home)
    }

    @Test
    fun aBlankQueryNeverReachesTheSearch() {
        type("  ")
        scheduler.runAllBackground()
        assertTrue(session().searchCalls.isEmpty())
        assertTrue(model.content is VaultContent.Home)
    }

    @Test
    fun theKindFilterNarrowsTheSearch() {
        type("example")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        scheduler.runAllBackground()
        assertEquals(10, titles().size)
        model.selectKind(ItemKind.Card)
        scheduler.runAllBackground()
        assertEquals(listOf("Example card"), titles())
        assertEquals(ItemKind.Card, session().searchCalls.last().second)
    }

    @Test
    fun theKindFilterNarrowsTheFullListWithAnEmptyQuery() {
        model.open()
        scheduler.runAllBackground()
        model.selectKind(ItemKind.Login)
        scheduler.runAllBackground()
        val list = model.content as VaultContent.Items
        assertFalse(list.fromSearch)
        assertEquals(listOf("Example mail", "Example shop"), titles())
        model.selectKind(null)
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Home)
    }

    @Test
    fun theHomeListsEveryItemWithoutAnotherTap() {
        model.open()
        scheduler.runAllBackground()
        val home = model.content as VaultContent.Home
        assertEquals(10, home.allItems.size)
        assertFalse(model.back())
    }

    @Test
    fun backClearsTheQueryBeforeLeavingTheHome() {
        model.open()
        scheduler.runAllBackground()
        type("shop")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        scheduler.runAllBackground()
        assertTrue(model.back())
        assertEquals("", model.query.text.toString())
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Home)
        assertFalse(model.back())
    }

    @Test
    fun lockingClearsTheQueryTheKindTheResultsAndTheName() {
        model.open()
        scheduler.runAllBackground()
        type("shop")
        model.selectKind(ItemKind.Login)
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        scheduler.runAllBackground()
        assertEquals(listOf("Example shop"), titles())
        sessions.lock()
        assertEquals("", model.query.text.toString())
        assertNull(model.kind)
        assertEquals("", model.vaultName)
        assertTrue(model.content is VaultContent.Loading)
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun lockingDropsAResultThatIsStillRunning() {
        type("shop")
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        sessions.lock()
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Loading)
        assertEquals("", model.vaultName)
    }

    @Test
    fun lockingCancelsAPendingDebounce() {
        type("shop")
        sessions.lock()
        assertEquals(0, scheduler.pendingDelayed())
        scheduler.advance(SEARCH_DEBOUNCE_MS)
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Loading)
    }

    @Test
    fun reopeningAfterALockLoadsHomeAgain() {
        model.open()
        scheduler.runAllBackground()
        sessions.lock()
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model.open()
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Home)
        assertEquals("Example vault", model.vaultName)
    }

    @Test
    fun aLockedSessionShowsNothingInsteadOfAnError() {
        sessions.lock()
        model.open()
        scheduler.runAllBackground()
        assertTrue(model.content is VaultContent.Loading)
    }

    @Test
    fun clearingTheViewModelStopsTheWorkAndReleasesTheLockListener() {
        model.open()
        scheduler.runAllBackground()
        model.release()
        assertEquals(1, scheduler.shutdowns)
        assertTrue(model.content is VaultContent.Loading)
        model.open()
        assertTrue(scheduler.background.isEmpty())
    }
}
