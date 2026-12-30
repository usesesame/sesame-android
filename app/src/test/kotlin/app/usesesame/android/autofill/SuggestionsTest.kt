package app.usesesame.android.autofill

import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.LoginSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class SuggestionsTest {
    private fun login(id: String, likely: Boolean, username: String = "river.otter") =
        LoginSummary(id, "Login $id", username, "login.example.test", likely)

    @Test
    fun whileLockedOnlyUnlockingIsOffered() {
        assertEquals(listOf(Suggestion.Unlock), suggestionsFor(null))
    }

    @Test
    fun likelyLoginsAreNamedAndTheOthersStayReachable() {
        assertEquals(
            listOf(Suggestion.Login("1", "Login 1", "river.otter"), Suggestion.OtherLogins),
            suggestionsFor(listOf(login("1", true), login("2", false))),
        )
    }

    @Test
    fun everyMatchForAWebsiteIsNamedWithoutAnExtraEntry() {
        assertEquals(
            listOf("1", "2"),
            suggestionsFor(listOf(login("1", true), login("2", true))).map { (it as Suggestion.Login).id },
        )
    }

    @Test
    fun manyMatchesAreCutButStayReachable() {
        val suggestions = suggestionsFor(List(9) { login("$it", true) })
        assertEquals(MAX_NAMED_SUGGESTIONS + 1, suggestions.size)
        assertEquals(Suggestion.OtherLogins, suggestions.last())
    }

    @Test
    fun noLikelyLoginOffersToOpenSesame() {
        assertEquals(listOf(Suggestion.Open), suggestionsFor(listOf(login("1", false))))
        assertEquals(listOf(Suggestion.Open), suggestionsFor(emptyList()))
    }

    @Test
    fun hiddenCharactersInALoginNameAreNotShown() {
        val disguised = LoginSummary("1", "Exam\u202eple\u2066", "river\u2028.otter", "", likely = true)
        assertEquals(listOf(Suggestion.Login("1", "Example", "river.otter")), suggestionsFor(listOf(disguised)))
    }

    @Test
    fun theTappedLoginIsPickedOnlyWhileItIsStillInTheList() {
        val logins = listOf(login("1", true), login("2", false))
        assertEquals("2", suggestedLogin(logins, "2", onWebsite = false)?.id)
        assertNull(suggestedLogin(logins, "gone", onWebsite = false))
        assertNull(suggestedLogin(listOf(login("1", true)), "gone", onWebsite = true))
    }

    @Test
    fun aSingleLoginIsPickedForAWebsiteButNotForAnApp() {
        val only = listOf(login("1", true))
        assertEquals("1", suggestedLogin(only, null, onWebsite = true)?.id)
        assertNull(suggestedLogin(only, null, onWebsite = false))
        assertNull(suggestedLogin(only + login("2", true), null, onWebsite = true))
    }

    @Test
    fun aLoginWithoutAUsernameIsNotOfferedWhenOnlyTheUsernameIsFilled() {
        val logins = listOf(login("1", true, username = ""), login("2", true))
        assertEquals(listOf("2"), loginsToOffer(logins, fillsPassword = false).map { it.id })
        assertEquals(listOf("1", "2"), loginsToOffer(logins, fillsPassword = true).map { it.id })
    }

    @Test
    fun aRequestThatChangedSinceTheSuggestionIsRefused() {
        val shown = FillTarget("com.android.chrome", listOf("a".repeat(64)), "https://northwind.test")
        val ready = FillContextResult.Ready(Requester(shown, "Chrome"), null, null)
        assertSame(ready, refuseIfRequesterChanged(ready, shown.copy()))
        val refused = FillContextResult.Refused(FillRefusal.RequesterChanged)
        listOf(
            null,
            shown.copy(webOrigin = "https://evil.test"),
            shown.copy(webOrigin = null),
            shown.copy(packageName = "test.example.app"),
            shown.copy(signingCertSha256 = listOf("b".repeat(64))),
        ).forEach { assertEquals(refused, refuseIfRequesterChanged(ready, it)) }
    }
}
