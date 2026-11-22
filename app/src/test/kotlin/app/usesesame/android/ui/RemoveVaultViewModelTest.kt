package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.RemovalSyncOutcome
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RemoveVaultViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 0L }, NoIdleScheduler())
    private val forgotten = mutableListOf<String?>()
    private lateinit var model: RemoveVaultViewModel

    private fun session(): FakeSession = engine.sessions.single()

    @Before
    fun setUp() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = RemoveVaultViewModel(sessions, scheduler) { vaultId ->
            forgotten.add(vaultId)
            true
        }
        model.open()
        model.requestPassword()
    }

    @Test
    fun aWrongPasswordKeepsTheVaultAndShowsTheReason() {
        val typed = "fictional-wrong-password".toByteArray()
        model.submit(typed)
        scheduler.settle()
        assertEquals(RemoveVaultStage.Password, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.PasswordIncorrect), model.error)
        assertEquals(1, session().deleteLocalVaultCalls)
        assertFalse(session().deletedLocally)
        assertTrue(sessions.isUnlocked())
        assertTrue(typed.all { it == 0.toByte() })
        assertTrue(forgotten.isEmpty())
        assertNull(model.notice)
    }

    @Test
    fun aWrongPasswordShowsNoSyncNoticeEvenWhenSyncWouldNotBeReached() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit("fictional-wrong-password".toByteArray())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Password, model.stage)
        assertNull(model.notice)
        assertFalse(model.done)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun cancellingLeavesTheVaultAndTheLinkAlone() {
        assertTrue(model.cancel())
        assertTrue(sessions.isUnlocked())
        assertEquals(0, session().deleteLocalVaultCalls)
        assertTrue(forgotten.isEmpty())
        assertFalse(model.done)
    }

    @Test
    fun cancellingDuringRemovalIsRefused() {
        scheduler.deferMain = true
        model.submit(engine.correctPassword.copyOf())
        scheduler.runBackground()
        assertFalse(model.cancel())
        scheduler.deferMain = false
        scheduler.settle()
        assertTrue(model.done)
    }

    @Test
    fun successDeletesTheVaultLocksTheSessionAndForgetsItsLink() {
        val typed = engine.correctPassword.copyOf()
        model.submit(typed)
        scheduler.settle()
        assertTrue(model.done)
        assertNull(model.error)
        assertTrue(session().deletedLocally)
        assertTrue(session().locked)
        assertFalse(sessions.isUnlocked())
        assertEquals(listOf("fictional-vault-id"), forgotten)
        assertTrue(typed.all { it == 0.toByte() })
    }

    @Test
    fun leavingSyncTellsThePersonAndWaitsBeforeLockingTheSession() {
        session().removalSyncOutcome = RemovalSyncOutcome.Left
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        assertEquals(RemoveVaultCopy.LEFT_SYNC, model.notice)
        assertFalse(model.done)
        assertTrue(sessions.isUnlocked())
        assertEquals(listOf("fictional-vault-id"), forgotten)
        model.finish()
        scheduler.settle()
        assertTrue(model.done)
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun aLeaveThatDidNotReachTheServerTellsThePersonToRemoveThePhoneElsewhere() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        assertEquals(RemoveVaultCopy.NOT_REACHED, model.notice)
        assertTrue(RemoveVaultCopy.NOT_REACHED.contains("remove this phone from the device list"))
        assertFalse(model.done)
        assertTrue(session().deletedLocally)
        model.finish()
        scheduler.settle()
        assertTrue(model.done)
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun theSyncNoticeCannotBeCancelledAwayOrFinishedTwice() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        model.requestPassword()
        model.backToConfirm()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        model.finish()
        model.finish()
        scheduler.settle()
        assertTrue(model.done)
    }

    @Test
    fun removingAgainClearsTheEarlierNotice() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        model.finish()
        scheduler.settle()
        model.open()
        assertNull(model.notice)
        assertEquals(RemoveVaultStage.Confirm, model.stage)
        assertFalse(model.done)
    }
}
