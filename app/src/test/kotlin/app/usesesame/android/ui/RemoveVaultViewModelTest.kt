package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.RemovalSyncOutcome
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRemoval
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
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
        model = RemoveVaultViewModel(sessions, scheduler, { !session().deletedLocally }) { vaultId ->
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
    fun leavingSyncTellsThePersonAndLocksTheSessionAtOnce() {
        session().removalSyncOutcome = RemovalSyncOutcome.Left
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        assertEquals(RemoveVaultCopy.LEFT_SYNC, model.notice)
        assertFalse(model.done)
        assertFalse(sessions.isUnlocked())
        assertEquals(listOf("fictional-vault-id"), forgotten)
        model.finish()
        assertTrue(model.done)
    }

    @Test
    fun theServerNoticeSurvivesTheSessionLockingBeforeDone() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        sessions.lock()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        assertEquals(RemoveVaultCopy.NOT_REACHED, model.notice)
        assertFalse(model.done)
        model.finish()
        assertTrue(model.done)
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
        assertFalse(sessions.isUnlocked())
        model.finish()
        assertTrue(model.done)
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
        assertTrue(model.done)
    }

    @Test
    fun removingAgainClearsTheEarlierNotice() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        model.finish()
        model.open()
        assertNull(model.notice)
        assertEquals(RemoveVaultStage.Confirm, model.stage)
        assertFalse(model.done)
    }

    @Test
    fun aVaultThatCouldNotBeDeletedIsReportedAsKeptWithSyncRemoved() {
        session().removalSyncOutcome = RemovalSyncOutcome.Left
        session().vaultRemoval = VaultRemoval.Kept
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Stopped, model.stage)
        val notice = model.notice.orEmpty()
        assertTrue(notice.contains("the vault is still here"))
        assertTrue(notice.contains("Sesame removed Sync from this phone"))
        assertTrue(notice.contains("Sesame told Sync that this phone left."))
        assertFalse(sessions.isUnlocked())
        assertTrue(forgotten.isEmpty())
        assertFalse(model.done)
        model.finish()
        assertTrue(model.done)
    }

    @Test
    fun aVaultThatCouldNotBeDeletedStillSaysWhenSyncWasNotReached() {
        session().removalSyncOutcome = RemovalSyncOutcome.NotReached
        session().vaultRemoval = VaultRemoval.Kept
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertTrue(model.notice.orEmpty().contains("remove this phone from the device list"))
    }

    @Test
    fun aSyncWipeThatFailedLeavesTheVaultUnlockedAndSaysTheVaultIsUnchanged() {
        session().removalSyncOutcome = RemovalSyncOutcome.Left
        session().vaultRemoval = VaultRemoval.SyncNotWiped
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Stopped, model.stage)
        val notice = model.notice.orEmpty()
        assertTrue(notice.contains("could not remove all Sync data"))
        assertTrue(notice.contains("The vault is unchanged."))
        assertTrue(notice.contains("Sesame told Sync that this phone left."))
        assertTrue(sessions.isUnlocked())
        assertTrue(forgotten.isEmpty())
        model.finish()
        assertTrue(model.done)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun leftoverFilesAreReportedAfterTheVaultIsGone() {
        session().vaultRemoval = VaultRemoval.LeftoverFiles
        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(RemoveVaultStage.Removed, model.stage)
        assertTrue(model.notice.orEmpty().contains("could not delete every file"))
        assertFalse(sessions.isUnlocked())
        assertEquals(listOf("fictional-vault-id"), forgotten)
    }

    @Test
    fun aTouchOnTheUiThreadDoesNotWaitForTheRemoval() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        session().duringDelete = {
            entered.countDown()
            release.await(20, TimeUnit.SECONDS)
        }
        model.submit(engine.correctPassword.copyOf())
        val removal = thread { scheduler.runBackground() }
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        val touched = CountDownLatch(1)
        val touch = thread {
            sessions.onUserInteraction()
            touched.countDown()
        }

        val returnedInTime = touched.await(1, TimeUnit.SECONDS)
        release.countDown()
        removal.join(10_000)
        touch.join(10_000)

        assertTrue(returnedInTime)
    }

    @Test
    fun aLockWhileTheRemovalRunsDoesNotWaitForIt() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        session().duringDelete = {
            entered.countDown()
            release.await(20, TimeUnit.SECONDS)
        }
        model.submit(engine.correctPassword.copyOf())
        val removal = thread { scheduler.runBackground() }
        assertTrue(entered.await(10, TimeUnit.SECONDS))
        val locked = CountDownLatch(1)
        val lock = thread {
            sessions.lock()
            locked.countDown()
        }

        val returnedInTime = locked.await(1, TimeUnit.SECONDS)
        release.countDown()
        removal.join(10_000)
        lock.join(10_000)

        assertTrue(returnedInTime)
    }

    @Test
    fun aFailureAfterTheVaultIsGoneStillForgetsTheLinkAndLocks() {
        session().failAfterDeleting = VaultException(VaultErrorKind.StorageFailed)

        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()

        assertTrue(session().deletedLocally)
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertEquals(listOf("fictional-vault-id"), forgotten)
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun aFailureBeforeTheVaultIsGoneKeepsTheLinkAndTheSession() {
        session().deleteLocalVaultFailure = VaultException(VaultErrorKind.StorageFailed)

        model.submit(engine.correctPassword.copyOf())
        scheduler.settle()

        assertFalse(session().deletedLocally)
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertTrue(forgotten.isEmpty())
        assertTrue(sessions.isUnlocked())
    }
}
