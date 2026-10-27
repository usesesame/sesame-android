package app.usesesame.android.autofill

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineSuggestionsTest {
    @Test
    fun noRoomForSuggestionsMeansNoInlinePresentation() {
        assertFalse(allowsInlineSuggestions(0))
        assertFalse(allowsInlineSuggestions(-1))
    }

    @Test
    fun roomForOneSuggestionAllowsInlinePresentation() {
        assertTrue(allowsInlineSuggestions(1))
        assertTrue(allowsInlineSuggestions(5))
    }
}
