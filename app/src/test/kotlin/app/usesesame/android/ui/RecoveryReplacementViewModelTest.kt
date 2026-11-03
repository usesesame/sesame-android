package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.RecoveryReplacementStatus
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryReplacementViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 0L }, NoIdleScheduler())
    private val model = RecoveryReplacementViewModel(sessions, scheduler)

    init { sessions.unlock("/v", engine.correctPassword.copyOf()) }

    @Test
    fun requestRequiresPasswordAndWipesIt() {
        val password = engine.correctPassword.copyOf()
        model.request(password)
        scheduler.settle()
        assertArrayEquals(ByteArray(password.size), password)
        assertTrue(model.status!!.pending)
        assertFalse(model.status!!.ready)
    }

    @Test
    fun wrongPasswordIsWipedAndDoesNotRequest() {
        val password = "fictional-wrong-password".toByteArray()
        model.request(password)
        scheduler.settle()
        assertArrayEquals(ByteArray(password.size), password)
        assertEquals(VaultErrorKind.PasswordIncorrect, model.error)
        assertFalse(engine.sessions.single().replacementStatus.pending)
    }

    @Test
    fun completionRequiresReadinessAndWipesPassword() {
        val password = engine.correctPassword.copyOf()
        model.complete(password)
        scheduler.settle()
        assertArrayEquals(ByteArray(password.size), password)
        assertEquals(VaultErrorKind.RecoveryNotReady, model.error)
        assertEquals(null, model.result)
    }

    @Test
    fun completionReturnsKitOnceAndLeaveWipesIt() {
        engine.sessions.single().replacementStatus = RecoveryReplacementStatus(true, 0uL, true)
        model.complete(engine.correctPassword.copyOf())
        scheduler.settle()
        val kit = model.result!!.recoveryKit
        model.leave()
        assertArrayEquals(ByteArray(kit.size), kit)
        assertEquals(null, model.result)
    }

    @Test
    fun completionAfterLockWipesReturnedKit() {
        engine.sessions.single().replacementStatus = RecoveryReplacementStatus(true, 0uL, true)
        val password = engine.correctPassword.copyOf()
        model.complete(password)
        sessions.lock()
        assertArrayEquals(ByteArray(password.size), password)
        scheduler.settle()
        assertArrayEquals(ByteArray(password.size), password)
        assertEquals(null, model.result)
    }
}
