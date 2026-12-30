package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthCategory
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.HealthReport
import app.usesesame.android.vault.ReuseGroup
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HealthViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private lateinit var model: HealthViewModel

    private fun item(id: String, title: String, vararg kinds: FindingKind) =
        HealthItem(id, title, "$id.person", kinds.toList(), app.usesesame.android.vault.ItemKind.Login)

    private val mail = item("mail", "Example mail", FindingKind.Reused)
    private val shop = item("shop", "Example shop", FindingKind.Reused, FindingKind.Old)
    private val forum = item("forum", "Example forum", FindingKind.Reused)
    private val router = item("router", "Example router", FindingKind.Weak, FindingKind.Common)

    private val report = HealthReport(
        loginCount = 9,
        cleanCount = 4,
        categories = listOf(
            HealthCategory(FindingKind.Reused, 3, listOf(forum, mail, shop)),
            HealthCategory(FindingKind.CompromisedPattern, 0, emptyList()),
            HealthCategory(FindingKind.Weak, 1, listOf(router)),
            HealthCategory(FindingKind.Common, 1, listOf(router)),
            HealthCategory(FindingKind.Old, 1, listOf(shop)),
        ),
        reuseGroups = listOf(ReuseGroup(1, listOf("mail", "shop", "forum"))),
    )

    @Before
    fun setUp() {
        engine.healthReport = report
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = HealthViewModel(sessions, scheduler)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun loaded() = model.content as HealthContent.Loaded

    @Test
    fun showingTheScreenReadsTheReportOffTheCallingThread() {
        model.onShown()
        assertTrue(model.content is HealthContent.Loading)
        assertEquals(0, session().healthCalls)
        scheduler.settle()
        assertEquals(1, session().healthCalls)
        assertEquals(report, loaded().report)
    }

    @Test
    fun categoriesWithFindingsComeFirstAndEmptyOnesGoToTheNoIssuesGroup() {
        model.onShown()
        scheduler.settle()
        val layout = loaded().layout
        assertEquals(
            listOf(FindingKind.Reused, FindingKind.Weak, FindingKind.Common, FindingKind.Old),
            layout.sections.map { it.kind },
        )
        assertEquals(listOf(3, 1, 1, 1), layout.sections.map { it.count })
        assertEquals(listOf(FindingKind.CompromisedPattern), layout.clear)
    }

    @Test
    fun reusedLoginsAreGroupedByTheirSharedPasswordInGroupOrder() {
        model.onShown()
        scheduler.settle()
        val reused = loaded().layout.sections.first()
        assertEquals(1, reused.groups.size)
        assertEquals("Same password on 3 logins", reused.groups.single().heading)
        assertEquals(listOf("mail", "shop", "forum"), reused.groups.single().items.map { it.id })
    }

    @Test
    fun aReusedLoginOutsideEveryGroupStillAppearsUnderNoHeading() {
        session().healthReport = report.copy(reuseGroups = listOf(ReuseGroup(1, listOf("mail", "shop"))))
        model.onShown()
        scheduler.settle()
        val groups = loaded().layout.sections.first().groups
        assertEquals(listOf("Same password on 2 logins", null), groups.map { it.heading })
        assertEquals(listOf("forum"), groups.last().items.map { it.id })
    }

    @Test
    fun aVaultWithNoFindingsHasOnlyTheNoIssuesGroup() {
        val clean = HealthReport(
            3,
            3,
            FindingKind.entries.map { HealthCategory(it, 0, emptyList()) },
            emptyList(),
        )
        val layout = healthLayout(clean)
        assertTrue(layout.sections.isEmpty())
        assertEquals(FindingKind.entries, layout.clear)
    }

    @Test
    fun leavingTheScreenDropsTheReportAndShowingItAgainReadsAgain() {
        model.onShown()
        scheduler.settle()
        model.onLeft()
        assertTrue(model.content is HealthContent.Loading)
        model.onShown()
        scheduler.settle()
        assertEquals(2, session().healthCalls)
        assertEquals(report, loaded().report)
    }

    @Test
    fun aReportThatArrivesAfterLeavingIsDiscarded() {
        model.onShown()
        model.onLeft()
        scheduler.settle()
        assertTrue(model.content is HealthContent.Loading)
    }

    @Test
    fun lockDropsTheReport() {
        model.onShown()
        scheduler.settle()
        sessions.lock()
        assertTrue(model.content is HealthContent.Loading)
    }

    @Test
    fun aReportThatArrivesAfterLockIsDiscarded() {
        scheduler.deferMain = true
        model.onShown()
        scheduler.runBackground()
        sessions.lock()
        scheduler.runMain()
        assertTrue(model.content is HealthContent.Loading)
    }

    @Test
    fun aFailureIsShownWithItsKind() {
        session().healthFailure = VaultErrorKind.Internal
        model.onShown()
        scheduler.settle()
        assertEquals(VaultErrorKind.Internal, (model.content as HealthContent.Failed).kind)
    }

    @Test
    fun readingAfterLockShowsNothingAndNoFailure() {
        sessions.lock()
        model.onShown()
        scheduler.settle()
        assertTrue(model.content is HealthContent.Loading)
    }

    @Test
    fun releasingTheModelStopsItAndShutsTheSchedulerDown() {
        model.onShown()
        scheduler.settle()
        model.release()
        assertTrue(model.content is HealthContent.Loading)
        model.onShown()
        scheduler.settle()
        assertTrue(model.content is HealthContent.Loading)
        assertEquals(1, scheduler.shutdowns)
    }

    @Test
    fun theSummaryUsesTheSingularForOneLogin() {
        assertEquals("All logins look good", HealthCopy.verdict(9, 9))
        assertEquals("1 login needs a look", HealthCopy.verdict(8, 9))
        assertEquals("5 logins need a look", HealthCopy.verdict(4, 9))
        assertEquals("1 of 1 login in good shape", HealthCopy.summary(1, 1))
        assertEquals("4 of 9 logins in good shape", HealthCopy.summary(4, 9))
        assertEquals("This vault has no logins.", HealthCopy.summary(0, 0))
        assertEquals("1 category clear", HealthCopy.clearCount(1))
        assertEquals("2 categories clear", HealthCopy.clearCount(2))
    }

    @Test
    fun everyKindHasATitleAndTwoSentencesWithoutDashes() {
        FindingKind.entries.forEach {
            listOf(HealthCopy.categoryTitle(it), HealthCopy.activeText(it), HealthCopy.clearText(it)).forEach { text ->
                assertTrue(text.isNotEmpty())
                assertTrue(!text.contains("—") && !text.contains("–"))
            }
        }
    }
    @Test
    fun cardFindingsOpenTheCardKind() {
        val card = HealthItem("fictional-card", "Example card", "Example", listOf(FindingKind.ExpiredCard), app.usesesame.android.vault.ItemKind.Card)
        assertEquals(app.usesesame.android.vault.ItemKind.Card, card.toSummary().kind)
    }

}

