package app.usesesame.android.biometric

import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.VaultException
import java.io.File
import java.security.KeyStoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private object NeverIdle : IdleScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
    override fun cancel() = Unit
}

class OldQuickUnlockTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { folder.newFile("device-unlock.v1") }

    @Test
    fun theOldDataStaysUntilTheMasterPasswordOpensTheVault() {
        val current = folder.newFile("biometric-unlock.bin").apply { writeText("current") }
        var keysDeleted = 0
        val old = OldQuickUnlock(file) { keysDeleted += 1 }
        val engine = FakeVaultEngine()
        val sessions = SessionHolder(engine, { 0L }, NeverIdle)
        sessions.addUnlockListener { old.remove() }

        assertThrows(VaultException::class.java) { sessions.unlock("/vault", "a wrong guess".toByteArray()) }
        assertTrue(old.wasOn)
        assertEquals(0, keysDeleted)

        sessions.unlock("/vault", engine.correctPassword.copyOf())
        assertFalse(old.wasOn)
        assertEquals(1, keysDeleted)
        assertEquals("current", current.readText())
    }

    @Test
    fun theFileGoesEvenWhenThePhoneRefusesToDeleteTheKey() {
        val old = OldQuickUnlock(file) { throw KeyStoreException() }
        old.remove()
        assertFalse(file.exists())
    }

    @Test
    fun whatAnInterruptedSetupLeftBehindGoesToo() {
        val halfWritten = folder.newFile("device-unlock.v1.new")
        var keysDeleted = 0
        val old = OldQuickUnlock(File(folder.root, "device-unlock.v1")) { keysDeleted += 1 }
        assertFalse(old.wasOn)
        old.remove()
        assertFalse(halfWritten.exists())
        assertEquals(1, keysDeleted)
    }
}
