package app.usesesame.android.biometric

import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.SETUP_KIT
import app.usesesame.android.vault.VaultException
import java.io.File
import java.security.KeyStoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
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

    private val engine = FakeVaultEngine()
    private val sessions = SessionHolder(engine, { 0L }, NeverIdle)
    private val keysDeleted = mutableListOf<String>()
    private val current by lazy { File(folder.root, "biometric-unlock.bin") }

    @Before
    fun theOldVersionHadQuickUnlockOn() {
        listOf("device-unlock.v1", "device-unlock.v1.new").forEach { File(folder.root, it).writeText("old") }
        current.writeText("current")
    }

    private fun afterTheUpdate(deleteKey: (String) -> Unit = { keysDeleted += it }) =
        OldQuickUnlock(folder.root, sessions, deleteKey)

    private fun assertEverythingIsStillThere(old: OldQuickUnlock) {
        assertTrue(old.wasOn)
        assertEquals(3, folder.root.list()?.size)
        assertEquals(emptyList<String>(), keysDeleted)
    }

    private fun assertOnlyTheOldDataIsGone(old: OldQuickUnlock) {
        assertFalse(old.wasOn)
        assertEquals(listOf("biometric-unlock.bin"), folder.root.list()?.toList())
        assertEquals("current", current.readText())
        assertEquals(listOf("sesame.device-unlock.v1"), keysDeleted)
    }

    @Test
    fun theOldDataStaysUntilTheMasterPasswordOpensTheVault() {
        val old = afterTheUpdate()
        assertThrows(VaultException::class.java) { sessions.unlock("/vault", "a wrong guess".toByteArray()) }
        assertEverythingIsStillThere(old)

        sessions.unlock("/vault", engine.correctPassword.copyOf())
        assertOnlyTheOldDataIsGone(old)
    }

    @Test
    fun theOldDataStaysUntilTheRecoveryKitOpensTheVault() {
        val old = afterTheUpdate()
        assertThrows(VaultException::class.java) { sessions.unlockRecovery("/vault", "a wrong kit".toByteArray()) }
        assertEverythingIsStillThere(old)

        sessions.unlockRecovery("/vault", SETUP_KIT.toByteArray())
        assertOnlyTheOldDataIsGone(old)
    }

    @Test
    fun aNewOrRestoredVaultRemovesTheOldData() {
        val old = afterTheUpdate()
        sessions.adopt(engine.unlock("/vault", engine.correctPassword.copyOf()), sessions.currentEpoch())
        assertOnlyTheOldDataIsGone(old)
    }

    @Test
    fun aVaultThatIsRefusedBecauseThePhoneLockedKeepsTheOldData() {
        val old = afterTheUpdate()
        val before = sessions.currentEpoch()
        sessions.lock()
        assertThrows(VaultException::class.java) {
            sessions.adopt(engine.unlock("/vault", engine.correctPassword.copyOf()), before)
        }
        assertEverythingIsStillThere(old)
    }

    @Test
    fun whatAnInterruptedSetupLeftBehindGoesToo() {
        File(folder.root, "device-unlock.v1").delete()
        val old = afterTheUpdate()
        assertFalse(old.wasOn)

        sessions.unlock("/vault", engine.correctPassword.copyOf())
        assertOnlyTheOldDataIsGone(old)
    }

    @Test
    fun aPhoneThatRefusesToDeleteTheKeyStillOpensSyncsAndLocks() {
        val old = afterTheUpdate { throw KeyStoreException() }
        var laterListeners = 0
        sessions.addUnlockListener { laterListeners += 1 }
        sessions.addLockListener { laterListeners += 1 }

        sessions.unlock("/vault", engine.correctPassword.copyOf())
        assertFalse(old.wasOn)
        assertEquals(listOf("biometric-unlock.bin"), folder.root.list()?.toList())
        assertEquals(1, laterListeners)
        assertTrue(sessions.isUnlocked())

        sessions.lock()
        assertEquals(2, laterListeners)
        assertFalse(sessions.isUnlocked())
        assertTrue(engine.sessions.single().closed)
    }
}
