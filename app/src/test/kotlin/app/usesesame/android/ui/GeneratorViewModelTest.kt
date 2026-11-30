package app.usesesame.android.ui

import app.usesesame.android.clipboard.ClipboardPort
import app.usesesame.android.clipboard.ClipReading
import app.usesesame.android.clipboard.testClipboard
import app.usesesame.android.generator.FakeGeneratorEngine
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.generator.Separator
import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeneratorViewModelTest {
    private class NoScheduler : IdleScheduler {
        var delay: Long? = null
        var action: (() -> Unit)? = null

        override fun postDelayed(delayMs: Long, action: () -> Unit) {
            delay = delayMs
            this.action = action
        }

        override fun cancel() {
            delay = null
            action = null
        }
    }

    private class RecordingPort : ClipboardPort {
        val copies = mutableListOf<String>()
        var token: String? = null

        override fun put(text: String, token: String) {
            copies.add(text)
            this.token = token
        }

        override fun read() = ClipReading.Readable(token)

        override fun clear() {
            token = null
        }

        override fun watch(onChange: () -> Unit) = Unit
    }

    private val generator = FakeGeneratorEngine()
    private val port = RecordingPort()
    private val clipboardScheduler = NoScheduler()
    private val vaultEngine = FakeVaultEngine()
    private val sessions = SessionHolder(vaultEngine, { 1_000L }, NoScheduler())
    private val model = GeneratorViewModel(
        generator,
        sessions,
        testClipboard(port, clipboardScheduler),
    )

    @Test
    fun startsWithNothingGenerated() {
        assertEquals("", model.value)
        assertEquals(GeneratorMode.Password, model.mode)
        assertEquals(PasswordOptions(), model.passwordOptions)
        assertEquals(PassphraseOptions(), model.passphraseOptions)
        assertTrue(generator.passwordCalls.isEmpty())
    }

    @Test
    fun openGeneratesOnceWhenThereIsNoValue() {
        model.open()
        assertEquals("fictional-password-1", model.value)
        assertEquals(20, model.entropyBits)
        model.open()
        assertEquals("fictional-password-1", model.value)
        assertEquals(1, generator.passwordCalls.size)
    }

    @Test
    fun regenerateReplacesTheValue() {
        model.open()
        model.regenerate()
        assertEquals("fictional-password-2", model.value)
    }

    @Test
    fun changingPasswordOptionsGeneratesAgainWithThem() {
        model.open()
        model.updatePassword(PasswordOptions(length = 33, symbols = false, avoidAmbiguous = false))
        assertEquals("fictional-password-2", model.value)
        assertEquals(33, generator.passwordCalls.last().length)
        assertFalse(generator.passwordCalls.last().symbols)
        assertEquals(33, model.entropyBits)
    }

    @Test
    fun theLengthIsKeptInsideTheDesktopRange() {
        model.updatePassword(PasswordOptions(length = 5))
        assertEquals(12, model.passwordOptions.length)
        model.updatePassword(PasswordOptions(length = 500))
        assertEquals(64, model.passwordOptions.length)
        assertEquals(64, generator.passwordCalls.last().length)
    }

    @Test
    fun theLastCharacterClassCannotBeSwitchedOff() {
        model.updatePassword(PasswordOptions(uppercase = false, numbers = false, symbols = false))
        val calls = generator.passwordCalls.size
        model.updatePassword(PasswordOptions(lowercase = false, uppercase = false, numbers = false, symbols = false))
        assertTrue(model.passwordOptions.lowercase)
        assertEquals(calls, generator.passwordCalls.size)
    }

    @Test
    fun switchingModeGeneratesAPassphraseAndKeepsEachModesOptions() {
        model.updatePassword(PasswordOptions(length = 30))
        model.selectMode(GeneratorMode.Passphrase)
        assertEquals("fictional-passphrase-2", model.value)
        assertEquals(6 * 13, model.entropyBits)
        model.updatePassphrase(PassphraseOptions(wordCount = 20, separator = Separator.Space))
        assertEquals(12, model.passphraseOptions.wordCount)
        assertEquals(Separator.Space, generator.passphraseCalls.last().separator)
        model.selectMode(GeneratorMode.Password)
        assertEquals(30, model.passwordOptions.length)
        assertEquals(30, generator.passwordCalls.last().length)
    }

    @Test
    fun selectingTheSameModeDoesNotGenerateAgain() {
        model.open()
        model.selectMode(GeneratorMode.Password)
        assertEquals(1, generator.passwordCalls.size)
    }

    @Test
    fun copySendsTheValueToTheSensitiveClipboardOnly() {
        model.open()
        model.copy()
        assertEquals(listOf("fictional-password-1"), port.copies)
        assertTrue(model.copied)
        assertEquals(30_000L, clipboardScheduler.delay)
    }

    @Test
    fun copyDoesNothingWithoutAValue() {
        model.copy()
        assertTrue(port.copies.isEmpty())
        assertFalse(model.copied)
    }

    @Test
    fun generatingAgainClearsTheCopiedNotice() {
        model.open()
        model.copy()
        model.regenerate()
        assertFalse(model.copied)
    }

    @Test
    fun anEngineFailureShowsNoValueAndAFailure() {
        generator.failWith(VaultErrorKind.Internal)
        model.open()
        assertEquals("", model.value)
        assertTrue(model.failed)
        assertEquals(0, model.entropyBits)
        generator.failure = null
        model.regenerate()
        assertFalse(model.failed)
        assertEquals("fictional-password-1", model.value)
    }

    @Test
    fun lockingTheVaultDropsTheGeneratedValue() {
        sessions.unlock("/vault/vault.sesame", "correct horse".toByteArray())
        model.open()
        model.copy()
        sessions.lock()
        assertEquals("", model.value)
        assertEquals(0, model.entropyBits)
        assertFalse(model.copied)
        assertFalse(model.failed)
    }

    @Test
    fun aClearedModelStopsListeningToLocks() {
        sessions.unlock("/vault/vault.sesame", "correct horse".toByteArray())
        model.open()
        model.release()
        assertEquals("", model.value)
        model.regenerate()
        sessions.lock()
        assertEquals("fictional-password-2", model.value)
    }

    @Test
    fun theValueIsNeverHeldByTheClipboardWhenItWasNotCopied() {
        model.open()
        assertNull(port.token)
    }
}
