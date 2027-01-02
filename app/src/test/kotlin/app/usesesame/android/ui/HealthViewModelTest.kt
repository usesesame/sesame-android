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

    private val library = item("library", "Example library", FindingKind.Old)
    private val offers = item("offers", "Example travel", FindingKind.TwoFactorSite)

    private val report = HealthReport(
        loginCount = 9,
        cleanCount = 4,
        categories = listOf(
            HealthCategory(FindingKind.Weak, 1, listOf(router)),
            HealthCategory(FindingKind.Common, 1, listOf(router)),
            HealthCategory(FindingKind.Reused, 3, listOf(forum, mail, shop)),
            HealthCategory(FindingKind.CompromisedPattern, 0, emptyList()),
            HealthCategory(FindingKind.Old, 2, listOf(library, shop)),
            HealthCategory(FindingKind.TwoFactorSite, 1, listOf(offers)),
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

    private fun HealthSection.ids() = sets.flatMap { set -> set.items.map { it.id } }

    @Test
    fun everyLoginIsListedOnceWithThePasswordProblemsFirst() {
        val sections = healthLayout(report).sections(null)
        assertEquals(listOf("Fix these first", "When you have time"), sections.map { it.title })
        assertEquals(listOf("router", "forum", "mail", "shop"), sections.first().ids())
        assertEquals(listOf("library"), sections.last().ids())
        assertEquals(listOf(4, 1), sections.map { it.count })
    }

    @Test
    fun startFixingOpensTheFirstItemOnTheScreen() {
        val card = item("card", "Example card", FindingKind.ExpiredCard)
        val withCard = report.copy(
            categories = report.categories + HealthCategory(FindingKind.ExpiredCard, 1, listOf(card)),
        )
        val layout = healthLayout(withCard)
        assertEquals("router", layout.first(null)?.id)
        assertEquals("card", layout.first(FindingKind.ExpiredCard)?.id)
        assertEquals("mail", layout.first(FindingKind.Reused)?.id)
        assertEquals("library", layout.first(FindingKind.Old)?.id)
    }

    @Test
    fun aRowNamesEveryProblemAndLeavesOutTheChosenOne() {
        val layout = healthLayout(report)
        fun reasons(id: String, chosen: FindingKind?) = layout.sections(chosen)
            .flatMap { section -> section.sets.flatMap { it.items } }
            .single { it.id == id }
            .let { HealthCopy.reasons(it.kinds, chosen) }
        assertEquals("Weak, common", reasons("router", null))
        assertEquals("Reused, over a year old", reasons("shop", null))
        assertEquals("Also over a year old", reasons("shop", FindingKind.Reused))
        assertEquals(null, reasons("mail", FindingKind.Reused))
        assertEquals(null, reasons("offers", FindingKind.TwoFactorSite))
        assertEquals(
            "Weak, common, reused, over a year old",
            HealthCopy.reasons(
                listOf(FindingKind.Weak, FindingKind.Common, FindingKind.Reused, FindingKind.Old, FindingKind.TwoFactorSite),
                null,
            ),
        )
    }

    @Test
    fun aKindThatIsGoneFallsBackToEverything() {
        val layout = healthLayout(report)
        assertEquals(FindingKind.Old, layout.shown(FindingKind.Old))
        assertEquals(null, layout.shown(FindingKind.Duplicate))
    }

    @Test
    fun sitesThatOfferTwoStepSignInAreNotListedAsProblems() {
        val layout = healthLayout(report.copy(categories = report.categories.filter { it.kind == FindingKind.TwoFactorSite }))
        assertEquals(null, layout.first(layout.shown(null)))
        assertEquals(listOf("offers"), layout.sections(layout.shown(null)).single().ids())
    }

    @Test
    fun checksWithoutFindingsHavePassed() {
        assertEquals(listOf(FindingKind.CompromisedPattern), healthLayout(report).passed)
    }

    @Test
    fun reusedLoginsAreGroupedByTheirSharedPasswordInGroupOrder() {
        val set = healthLayout(report).sections(FindingKind.Reused).single().sets.single()
        assertEquals("Same password on 3 logins", set.heading)
        assertEquals(listOf("mail", "shop", "forum"), set.items.map { it.id })
    }

    @Test
    fun aReusedLoginOutsideEveryGroupStillAppearsUnderNoHeading() {
        val layout = healthLayout(report.copy(reuseGroups = listOf(ReuseGroup(1, listOf("mail", "shop")))))
        val sets = layout.sections(FindingKind.Reused).single().sets
        assertEquals(listOf("Same password on 2 logins", null), sets.map { it.heading })
        assertEquals(listOf("forum"), sets.last().items.map { it.id })
    }

    @Test
    fun aVaultWithNoFindingsHasOnlyPassedChecks() {
        val clean = HealthReport(3, 3, FindingKind.entries.map { HealthCategory(it, 0, emptyList()) }, emptyList())
        val layout = healthLayout(clean)
        assertTrue(layout.sections(layout.shown(null)).isEmpty())
        assertEquals(FindingKind.entries, layout.passed)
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
    fun theVerdictCountsOnlyLoginsWithAPasswordProblem() {
        assertEquals("1 login needs a look", HealthCopy.verdict(1, 9, anyFound = true))
        assertEquals("5 logins need a look", HealthCopy.verdict(5, 9, anyFound = true))
        assertEquals("A few things to check", HealthCopy.verdict(0, 9, anyFound = true))
        assertEquals("No issues found", HealthCopy.verdict(0, 9, anyFound = false))
        assertEquals("No saved logins", HealthCopy.verdict(0, 0, anyFound = false))
        assertEquals("1 login checked", HealthCopy.checked(1))
        assertEquals("1 check passed", HealthCopy.passed(1))
        assertEquals("2 checks passed", HealthCopy.passed(2))
    }

    @Test
    fun cardFindingsOpenTheCardKind() {
        val card = HealthItem("fictional-card", "Example card", "Example", listOf(FindingKind.ExpiredCard), app.usesesame.android.vault.ItemKind.Card)
        assertEquals(app.usesesame.android.vault.ItemKind.Card, card.toSummary().kind)
    }

}

