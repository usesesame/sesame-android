package app.usesesame.android.generator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratorEngineTest {
    @Test
    fun passwordDefaultsMatchTheDesktop() {
        val options = PasswordOptions()
        assertEquals(20, options.length)
        assertTrue(options.lowercase && options.uppercase && options.numbers && options.symbols)
        assertTrue(options.avoidAmbiguous)
    }

    @Test
    fun passphraseDefaultsMatchTheDesktop() {
        val options = PassphraseOptions()
        assertEquals(6, options.wordCount)
        assertEquals(Separator.Hyphen, options.separator)
        assertTrue(options.capitalize)
        assertTrue(options.includeNumber)
    }

    @Test
    fun rangesMatchTheDesktop() {
        assertEquals(12, MIN_PASSWORD_LENGTH)
        assertEquals(64, MAX_PASSWORD_LENGTH)
        assertEquals(4, MIN_WORD_COUNT)
        assertEquals(12, MAX_WORD_COUNT)
    }

    @Test
    fun separatorsAreTheFourTheDesktopOffers() {
        assertEquals(listOf("-", "_", ".", " "), Separator.entries.map { it.value })
    }

    @Test
    fun strengthChangesAtTheDesktopThresholds() {
        assertEquals(Strength.VeryStrong, strengthOf(100))
        assertEquals(Strength.Strong, strengthOf(99))
        assertEquals(Strength.Strong, strengthOf(80))
        assertEquals(Strength.Fair, strengthOf(79))
        assertEquals(Strength.Fair, strengthOf(60))
        assertEquals(Strength.Weak, strengthOf(59))
        assertEquals(Strength.Weak, strengthOf(0))
    }

    @Test
    fun aPasswordOptionsValueWithNoClassSaysSo() {
        assertTrue(PasswordOptions().hasCharacterClass)
        assertTrue(
            !PasswordOptions(lowercase = false, uppercase = false, numbers = false, symbols = false)
                .hasCharacterClass,
        )
    }
}
