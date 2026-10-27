package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyTest {
    @Test
    fun everyErrorKindHasAPlainSentence() {
        VaultErrorKind.entries.forEach {
            val message = Copy.errorMessage(it)
            assertTrue(message.endsWith("."))
            assertFalse(message.contains("!"))
        }
    }

    @Test
    fun everyRefusalHasAPlainSentence() {
        val refusals = listOf(FillRefusal.NoPasswordField, FillRefusal.TooComplex) +
            RefusalReason.entries.map { FillRefusal.UnsafeRequester(it) }
        refusals.forEach { assertTrue(Copy.refusalMessage(it).endsWith(".")) }
    }

    @Test
    fun confirmTitleNamesTheLoginAndTheApp() {
        assertEquals("Fill ada@example.test into Example Login?", Copy.confirmTitle("ada@example.test", "Example Login"))
    }

    @Test
    fun everyKindHasALabelAndAFilterLabel() {
        ItemKind.entries.forEach {
            assertTrue(Copy.kindLabel(it).isNotEmpty())
            assertTrue(Copy.kindFilterLabel(it).isNotEmpty())
        }
        assertEquals("All", Copy.kindFilterLabel(null))
        assertEquals(ItemKind.entries.toSet(), kindFilterOrder.toSet())
        assertEquals(ItemKind.entries.size, kindFilterOrder.size)
    }

    @Test
    fun placeholderSentencesEndInAFullStopAndHaveNoDashes() {
        listOf(Copy.CODES_LATER, Copy.SETTINGS_LATER, Copy.NO_RESULTS, Copy.NO_ITEMS, Copy.NO_ITEMS_OF_KIND).forEach {
            assertTrue(it.endsWith("."))
            assertFalse(it.contains("\u2014") || it.contains("\u2013"))
        }
    }

    @Test
    fun passwordEncodingIsUtf8() {
        assertArrayEquals("päss€".toByteArray(Charsets.UTF_8), encodePassword("päss€"))
        assertEquals(0, encodePassword("").size)
    }
}
