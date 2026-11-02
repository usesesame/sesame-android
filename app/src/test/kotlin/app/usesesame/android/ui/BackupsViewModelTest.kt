package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.readBackup
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream

class BackupsViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private lateinit var model: BackupsViewModel

    private val backupText = "fictional-backup-file-content"
    private val secret = "fictional-otter-meadow-42"

    private val restoreCopy = SafetyCopy("sesame-before-restore-1.sesame", "restore", 1_700_000_000UL, 2048UL)
    private val importCopy = SafetyCopy("sesame-before-import-2.sesame", "import", 1_700_100_000UL, 4096UL)

    private fun inspection(
        case: ReplaceCase = ReplaceCase.SameVault,
        token: String = "fictional-token",
        backupIsOlder: Boolean = false,
        setupComplete: Boolean = true,
    ) = BackupInspection(
        token = token,
        vaultName = "Example vault",
        itemCount = 4,
        loginCount = 2,
        backupRevision = 5UL,
        phoneRevision = 5UL,
        sameVault = case != ReplaceCase.DifferentVault,
        changedOnPhone = case == ReplaceCase.SameVaultChangedOnPhone,
        backupIsOlder = backupIsOlder,
        setupComplete = setupComplete,
        case = case,
    )

    @Before
    fun setUp() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        session().backupInspection = inspection()
        session().safetyCopyList = listOf(restoreCopy, importCopy)
        model = BackupsViewModel(sessions, scheduler)
    }

    private fun session(): FakeSession = engine.sessions.last()

    private fun opened(): BackupsViewModel {
        model.open()
        scheduler.settle()
        return model
    }

    private fun picked(bytes: ByteArray = backupText.toByteArray(), name: String = "backup.sesame") =
        PickedExport(name = { name }, read = { bytes })

    private fun askingForPassword(bytes: ByteArray = backupText.toByteArray()): BackupsStage.Password {
        opened().chooseBackup(picked(bytes))
        scheduler.settle()
        return model.stage as BackupsStage.Password
    }

    private fun reviewing(case: ReplaceCase = ReplaceCase.SameVault): BackupsStage.Review {
        session().backupInspection = inspection(case)
        askingForPassword()
        model.check(secret.toByteArray())
        scheduler.settle()
        return model.stage as BackupsStage.Review
    }

    @Test
    fun openingLoadsTheStatusAndSafetyCopiesOffTheCallingThread() {
        model.open()
        assertNull(model.status)
        assertNull(model.safetyCopies)
        assertEquals(0, session().statusCalls)
        scheduler.settle()
        assertEquals(session().backupStatusValue, model.status)
        assertEquals(listOf(restoreCopy, importCopy), model.safetyCopies)
        assertEquals(1, session().statusCalls)
        assertNull(model.error)
    }

    @Test
    fun aFailedLoadShowsAMessageAndALockedOneShowsNothing() {
        session().statusFailure = VaultException(VaultErrorKind.StorageFailed)
        opened()
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertNull(model.status)
        session().statusFailure = VaultException(VaultErrorKind.Locked)
        model.leave()
        opened()
        assertNull(model.error)
    }

    @Test
    fun creatingABackupWritesTheStoredFileOnceAndWipesTheBytes() {
        opened()
        val written = mutableListOf<ByteArray>()
        model.saveBackup { written.add(it.copyOf()) }
        assertTrue(model.saving)
        assertTrue(written.isEmpty())
        scheduler.settle()
        assertEquals(1, written.size)
        assertArrayEquals(session().exportContent, written.single())
        assertTrue(session().exportedArrays.single().all { it == 0.toByte() })
        assertFalse(model.saving)
        assertEquals(BackupCopy.SAVED, model.notice)
        assertNull(model.error)
    }

    @Test
    fun aFailedWriteWipesTheBytesAndSaysTheFileWasNotWritten() {
        opened()
        model.saveBackup { throw java.io.IOException("fictional") }
        scheduler.settle()
        assertEquals(BackupCopy.SAVE_FAILED, model.error)
        assertNull(model.notice)
        assertFalse(model.saving)
        assertTrue(session().exportedArrays.single().all { it == 0.toByte() })
    }

    @Test
    fun anExportRefusedByTheVaultShowsItsMessageAndWritesNothing() {
        opened()
        session().exportFailure = VaultException(VaultErrorKind.StorageFailed)
        var wrote = false
        model.saveBackup { wrote = true }
        scheduler.settle()
        assertFalse(wrote)
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertFalse(model.saving)
    }

    @Test
    fun onlyOneBackupIsCreatedAtATime() {
        opened()
        var writes = 0
        model.saveBackup { writes += 1 }
        model.saveBackup { writes += 1 }
        scheduler.settle()
        assertEquals(1, writes)
    }

    @Test
    fun choosingAFileAsksForThePasswordWithoutReadingTheFile() {
        var reads = 0
        opened().chooseBackup(PickedExport(name = { "backup.sesame" }, read = { reads += 1; ByteArray(1) }))
        assertSame(BackupsStage.Opening, model.stage)
        scheduler.settle()
        val password = model.stage as BackupsStage.Password
        assertEquals("backup.sesame", (password.source as BackupSource.File).name)
        assertEquals(0, reads)
        assertTrue(session().inspectBackupCalls.isEmpty())
    }

    @Test
    fun checkingPassesTheBytesAndPasswordThenWipesBoth() {
        val bytes = backupText.toByteArray()
        askingForPassword(bytes)
        val password = secret.toByteArray()
        model.check(password)
        assertTrue((model.stage as BackupsStage.Password).checking)
        assertTrue(session().inspectBackupCalls.isEmpty())
        scheduler.settle()
        val review = model.stage as BackupsStage.Review
        assertEquals(inspection(), review.inspection)
        val (content, given) = session().inspectBackupCopies.single()
        assertArrayEquals(backupText.toByteArray(), content)
        assertArrayEquals(secret.toByteArray(), given)
        assertTrue(bytes.all { it == 0.toByte() })
        assertTrue(password.all { it == 0.toByte() })
        assertTrue(session().inspectBackupCalls.single().first.all { it == 0.toByte() })
    }

    @Test
    fun aFailedCheckWipesBothArraysToo() {
        session().inspectFailure = VaultException(VaultErrorKind.BackupUnreadable)
        val bytes = backupText.toByteArray()
        askingForPassword(bytes)
        val password = secret.toByteArray()
        model.check(password)
        scheduler.settle()
        assertTrue(bytes.all { it == 0.toByte() })
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun aCheckIsOnlyAcceptedOnThePasswordStepAndWipesAnyOtherPassword() {
        opened()
        val password = secret.toByteArray()
        model.check(password)
        scheduler.settle()
        assertTrue(password.all { it == 0.toByte() })
        assertSame(BackupsStage.Overview, model.stage)
        assertTrue(session().inspectBackupCalls.isEmpty())
    }

    @Test
    fun filesThatCannotBeUsedReturnToTheStartWithTheirOwnMessage() {
        listOf(
            VaultErrorKind.BackupUnreadable,
            VaultErrorKind.BackupNewerFormat,
            VaultErrorKind.BackupNotUpgradable,
            VaultErrorKind.StorageFailed,
        ).forEach { kind ->
            session().inspectFailure = VaultException(kind)
            askingForPassword()
            model.check(secret.toByteArray())
            scheduler.settle()
            assertSame(kind.name, BackupsStage.Overview, model.stage)
            assertEquals(kind.name, Copy.errorMessage(kind), model.error)
            model.leave()
        }
    }

    @Test
    fun aWrongPasswordStaysOnThePasswordStepAndAllowsAnotherTry() {
        session().inspectFailure = VaultException(VaultErrorKind.BackupWrongSecret)
        askingForPassword()
        model.check(secret.toByteArray())
        scheduler.settle()
        val again = model.stage as BackupsStage.Password
        assertFalse(again.checking)
        assertEquals(Copy.errorMessage(VaultErrorKind.BackupWrongSecret), model.passwordError)
        session().inspectFailure = null
        model.check(secret.toByteArray())
        scheduler.settle()
        assertTrue(model.stage is BackupsStage.Review)
        assertNull(model.passwordError)
        assertEquals(2, session().inspectBackupCalls.size)
    }

    @Test
    fun aFileOverTheLimitIsRefusedBeforeRustSeesIt() {
        val oversized = PickedExport(
            name = { "huge.sesame" },
            read = { readBackup(ByteArrayInputStream(ByteArray(64 * 1024 * 1024 + 1))) },
        )
        opened().chooseBackup(oversized)
        scheduler.settle()
        model.check(secret.toByteArray())
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(BackupCopy.TOO_LARGE, model.error)
        assertTrue(session().inspectBackupCalls.isEmpty())
    }

    @Test
    fun anUnexpectedReadFailureBecomesAnInternalError() {
        val failing = PickedExport(name = { "backup.sesame" }, read = { throw IllegalStateException("fictional") })
        opened().chooseBackup(failing)
        scheduler.settle()
        val password = secret.toByteArray()
        model.check(password)
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.Internal), model.error)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun replacingPassesTheTokenAndTheExactCaseAndLocksTheSession() {
        reviewing(ReplaceCase.SameVaultChangedOnPhone)
        assertTrue(sessions.isUnlocked())
        model.replace()
        assertTrue((model.stage as BackupsStage.Review).replacing)
        model.replace()
        scheduler.settle()
        assertEquals(
            listOf("fictional-token" to ReplaceCase.SameVaultChangedOnPhone),
            session().replaceCalls,
        )
        assertFalse(sessions.isUnlocked())
        assertSame(BackupsStage.Overview, model.stage)
        assertNull(model.error)
    }

    @Test
    fun everyCaseIsConfirmedAsInspected() {
        ReplaceCase.entries.forEach { case ->
            reviewing(case)
            model.replace()
            scheduler.settle()
            assertEquals(case.name, listOf("fictional-token" to case), session().replaceCalls)
            assertFalse(case.name, sessions.isUnlocked())
            sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        }
    }

    @Test
    fun aStaleTokenShowsTheStaleMessageAndReturnsToTheStart() {
        reviewing()
        session().pendingReplaceToken = null
        model.replace()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.BackupStale), model.error)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun aChangedCaseShowsTheMismatchMessage() {
        reviewing()
        session().pendingReplaceCase = ReplaceCase.DifferentVault
        model.replace()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.BackupCaseMismatch), model.error)
    }

    @Test
    fun aFailedReplaceKeepsTheSessionUnlockedAndCancelsThePendingReplace() {
        reviewing()
        session().replaceFailure = VaultException(VaultErrorKind.StorageFailed)
        model.replace()
        scheduler.settle()
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertEquals(1, session().cancelReplaceCalls)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun cancellingTheReviewCallsCancelReplace() {
        reviewing()
        model.cancelReview()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(1, session().cancelReplaceCalls)
        assertNull(session().pendingReplaceToken)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun backStepsThroughThePasswordAndReviewStepsAndThenLeaves() {
        assertFalse(opened().back())
        askingForPassword()
        assertTrue(model.back())
        assertSame(BackupsStage.Overview, model.stage)
        reviewing()
        assertTrue(model.back())
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(1, session().cancelReplaceCalls)
        assertNotNull(model.status)
        assertFalse(model.back())
    }

    @Test
    fun backDoesNothingWhileACheckOrReplaceIsRunning() {
        askingForPassword()
        model.check(secret.toByteArray())
        assertTrue(model.back())
        assertTrue((model.stage as BackupsStage.Password).checking)
        scheduler.settle()
        model.replace()
        assertTrue(model.back())
        assertTrue((model.stage as BackupsStage.Review).replacing)
    }

    @Test
    fun leavingAReviewCancelsThePendingReplaceAndLeavingTheOverviewDoesNot() {
        opened().leave()
        scheduler.settle()
        assertEquals(0, session().cancelReplaceCalls)
        reviewing()
        model.leave()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(1, session().cancelReplaceCalls)
        assertNull(model.status)
    }

    @Test
    fun lockingResetsEverything() {
        reviewing()
        model.saveBackup { }
        sessions.lock()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertNull(model.status)
        assertNull(model.safetyCopies)
        assertNull(model.error)
        assertNull(model.notice)
        assertNull(model.passwordError)
        assertNull(model.deleteCandidate)
        assertFalse(model.saving)
        assertFalse(model.deleting)
    }

    @Test
    fun aCheckThatFinishesAfterLockingIsIgnored() {
        askingForPassword()
        model.check(secret.toByteArray())
        scheduler.runBackground()
        sessions.lock()
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertNull(model.error)
    }

    @Test
    fun aLoadThatFinishesAfterLockingIsIgnored() {
        scheduler.deferMain = true
        model.open()
        scheduler.runBackground()
        sessions.lock()
        scheduler.runMain()
        assertNull(model.status)
        assertNull(model.safetyCopies)
        assertNull(model.error)
    }

    @Test
    fun aReplaceThatFinishesAfterLeavingStillLocksButShowsNothing() {
        reviewing()
        scheduler.deferMain = true
        model.replace()
        scheduler.runBackground()
        model.leave()
        scheduler.runMain()
        assertFalse(sessions.isUnlocked())
        assertSame(BackupsStage.Overview, model.stage)
        assertNull(model.error)
    }

    @Test
    fun anExportThatFinishesAfterLockingShowsNothingAndStillWipesTheBytes() {
        opened()
        scheduler.deferMain = true
        model.saveBackup { }
        scheduler.runBackground()
        sessions.lock()
        scheduler.runMain()
        assertNull(model.notice)
        assertNull(model.error)
        assertTrue(session().exportedArrays.single().all { it == 0.toByte() })
    }

    @Test
    fun restoringASafetyCopyAsksForThePasswordAndInspectsItByName() {
        opened().restoreSafetyCopy(importCopy)
        val password = model.stage as BackupsStage.Password
        assertSame(importCopy, (password.source as BackupSource.Safety).copy)
        val given = secret.toByteArray()
        model.check(given)
        scheduler.settle()
        assertEquals(importCopy.name, session().inspectSafetyCalls.single().first)
        assertArrayEquals(secret.toByteArray(), session().inspectSafetyPasswordCopies.single())
        assertTrue(given.all { it == 0.toByte() })
        val review = model.stage as BackupsStage.Review
        model.replace()
        scheduler.settle()
        assertEquals(review.inspection.token to review.inspection.case, session().replaceCalls.single())
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun aSafetyCopyThatIsGoneShowsItsMessageAndRefreshesTheList() {
        opened()
        session().safetyCopyList = listOf(importCopy)
        model.restoreSafetyCopy(restoreCopy)
        model.check(secret.toByteArray())
        scheduler.settle()
        assertSame(BackupsStage.Overview, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.SafetyCopyNotFound), model.error)
        assertEquals(listOf(importCopy), model.safetyCopies)
    }

    @Test
    fun deletingASafetyCopyNeedsConfirmation() {
        opened()
        model.requestDelete(restoreCopy)
        assertSame(restoreCopy, model.deleteCandidate)
        scheduler.settle()
        assertTrue(session().deletedSafetyCopies.isEmpty())
        model.keepSafetyCopy()
        assertNull(model.deleteCandidate)
        model.confirmDelete()
        scheduler.settle()
        assertTrue(session().deletedSafetyCopies.isEmpty())
        model.requestDelete(restoreCopy)
        model.confirmDelete()
        assertTrue(model.deleting)
        scheduler.settle()
        assertEquals(listOf(restoreCopy.name), session().deletedSafetyCopies)
        assertEquals(listOf(importCopy), model.safetyCopies)
        assertNull(model.deleteCandidate)
        assertFalse(model.deleting)
    }

    @Test
    fun aFailedDeleteShowsTheMessageAndKeepsTheList() {
        opened()
        session().deleteSafetyFailure = VaultException(VaultErrorKind.StorageFailed)
        model.requestDelete(restoreCopy)
        model.confirmDelete()
        scheduler.settle()
        assertEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), model.error)
        assertEquals(listOf(restoreCopy, importCopy), model.safetyCopies)
        assertNull(model.deleteCandidate)
    }

    @Test
    fun releasingCancelsThePendingReplaceAndShutsTheSchedulerDown() {
        reviewing()
        model.release()
        assertEquals(1, session().cancelReplaceCalls)
        assertEquals(1, scheduler.shutdowns)
        assertSame(BackupsStage.Overview, model.stage)
        assertNull(model.status)
        model.release()
        assertEquals(1, scheduler.shutdowns)
        model.open()
        scheduler.settle()
        assertNull(model.status)
    }

    @Test
    fun statusIsNotAskedForAfterRelease() {
        model.release()
        model.open()
        scheduler.settle()
        assertEquals(0, session().statusCalls)
        assertEquals(BackupStatus("Example vault", 3UL, 4, false, true, 1_700_000_000UL), session().backupStatusValue)
    }
}
