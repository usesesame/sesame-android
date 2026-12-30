package app.usesesame.android.autofill

import org.junit.Assert.assertEquals
import org.junit.Test

class InlineSuggestionsTest {
    private val first = Suggestion.Login("1", "Example mail", "river.otter")
    private val second = Suggestion.Login("2", "Example shop", "otter.river")

    @Test
    fun noRoomForSuggestionsMeansNoneOnTheKeyboard() {
        assertEquals(emptyList<Suggestion>(), keyboardSuggestions(listOf(Suggestion.Unlock), 0))
        assertEquals(emptyList<Suggestion>(), keyboardSuggestions(listOf(Suggestion.Unlock), -1))
    }

    @Test
    fun roomForOneShowsTheBestSuggestion() {
        assertEquals(listOf(Suggestion.Unlock), keyboardSuggestions(listOf(Suggestion.Unlock), 1))
        assertEquals(listOf(first), keyboardSuggestions(listOf(first, second, Suggestion.OtherLogins), 1))
    }

    @Test
    fun theWayToTheOtherLoginsStaysWhenRoomIsShort() {
        assertEquals(
            listOf(first, Suggestion.OtherLogins),
            keyboardSuggestions(listOf(first, second, Suggestion.OtherLogins), 2),
        )
    }
}
