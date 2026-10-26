package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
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
    fun loginCountUsesTheSingularForOne() {
        assertEquals("1 login", Copy.loginCount(1))
        assertEquals("0 logins", Copy.loginCount(0))
        assertEquals("1000 logins", Copy.loginCount(1000))
    }

    @Test
    fun passwordEncodingIsUtf8() {
        assertArrayEquals("päss€".toByteArray(Charsets.UTF_8), encodePassword("päss€"))
        assertEquals(0, encodePassword("").size)
    }
}
