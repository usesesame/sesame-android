package app.usesesame.android.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.RESUMED_KIT
import app.usesesame.android.vault.SETUP_KIT
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository
import java.io.IOException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SetupViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private val password = "fictional-otter-meadow-42"

    private fun model(seed: Int = 1) = SetupViewModel(
        VaultRepository(folder.root.resolve("vault"), engine),
        sessions,
        scheduler,
        Random(seed),
    )

    private fun bytes(text: String = password) = text.toByteArray()

    private fun SetupViewModel.created(): SetupViewModel {
        start()
        create(bytes(), bytes())
        scheduler.settle()
        return this
    }

    private fun SetupViewModel.confirming(): SetupViewModel {
        created()
        continueFromKit()
        return this
    }

    private fun groupOf(kit: String, index: Int) = kit.split('-')[index].toByteArray()

    private fun created(): FakeSession = engine.createdSessions.single()

    @Test
    fun startingShowsTheCreateStepAndCancelLeavesIt() {
        val model = model()
        assertNull(model.step)
        model.start()
        assertEquals(SetupStep.Create, model.step)
        assertTrue(model.back())
        assertNull(model.step)
        assertFalse(model.back())
    }

    @Test
    fun differentPasswordsAreRefusedAndBothBuffersAreWiped() {
        val model = model()
        model.start()
        val first = bytes()
        val second = bytes("fictional-otter-meadow-43")
        model.create(first, second)
        assertEquals(SetupProblem.PasswordsDiffer, model.problem)
        assertArrayEquals(ByteArray(first.size), first)
        assertArrayEquals(ByteArray(second.size), second)
        scheduler.settle()
        assertTrue(engine.creations.isEmpty())
        assertEquals(SetupStep.Create, model.step)
    }

    @Test
    fun aBadNameIsRefusedBeforeAnythingIsCreated() {
        val model = model()
        model.start()
        val secret = bytes()
        for (bad in listOf("", "   ", "n".repeat(MAX_VAULT_NAME_LENGTH + 1), "two\nlines")) {
            model.name.setTextAndPlaceCursorAtEnd(bad)
            model.create(secret, bytes())
            assertEquals(SetupProblem.NameInvalid, model.problem)
        }
        assertArrayEquals(ByteArray(secret.size), secret)
        scheduler.settle()
        assertTrue(engine.creations.isEmpty())
    }

    @Test
    fun anEmptyPasswordAsksForALongerOneBeforeAnythingIsCreated() {
        val model = model()
        model.start()
        model.name.setTextAndPlaceCursorAtEnd("Fictional phone vault")
        model.create(ByteArray(0), ByteArray(0))
        assertEquals(SetupProblem.Policy(PolicyRule.TooShort), model.problem)
        assertFalse(model.busy)
        scheduler.settle()
        assertTrue(engine.creations.isEmpty())
        assertEquals(SetupStep.Create, model.step)
    }

    @Test
    fun anEmptyPasswordWithATypedConfirmationAsksForALongerOneAndWipesTheConfirmation() {
        val model = model()
        model.start()
        val confirmation = bytes()
        model.create(ByteArray(0), confirmation)
        assertEquals(SetupProblem.Policy(PolicyRule.TooShort), model.problem)
        assertArrayEquals(ByteArray(confirmation.size), confirmation)
        scheduler.settle()
        assertTrue(engine.creations.isEmpty())
    }

    @Test
    fun anEmptyPasswordForSyncAsksForALongerOneBeforeAnythingIsCreated() {
        val model = model()
        model.startForSync()
        model.create(ByteArray(0), ByteArray(0))
        assertEquals(SetupProblem.Policy(PolicyRule.TooShort), model.problem)
        scheduler.settle()
        assertTrue(engine.creations.isEmpty())
    }

    @Test
    fun aPasswordTheCoreCannotReadIsCalledTooLongInBothFlows() {
        for (forSync in listOf(false, true)) {
            engine.createFailure = VaultException(VaultErrorKind.InvalidInput)
            val model = model()
            if (forSync) model.startForSync() else model.start()
            val secret = bytes("a".repeat(4097))
            model.create(secret, bytes("a".repeat(4097)))
            scheduler.settle()
            assertEquals(SetupProblem.PasswordTooLong, model.problem)
            assertEquals(Copy.SETUP_PASSWORD_TOO_LONG, Copy.setupProblem(model.problem!!))
            assertEquals(SetupStep.Create, model.step)
            assertArrayEquals(ByteArray(secret.size), secret)
            model.release()
        }
    }

    @Test
    fun creatingRunsOffTheCallingThreadAndPassesTheTrimmedNameAndPath() {
        val model = model()
        model.start()
        model.name.setTextAndPlaceCursorAtEnd("  Fictional phone vault  ")
        val secret = bytes()
        model.create(secret, bytes())
        assertTrue(model.busy)
        assertTrue(engine.creations.isEmpty())
        assertArrayEquals(bytes(), secret)
        scheduler.settle()
        val call = engine.creations.single()
        assertEquals("Fictional phone vault", call.name)
        assertTrue(call.destination.endsWith("/vault/vault.sesame"))
        assertArrayEquals(bytes(), call.password)
        assertArrayEquals(ByteArray(secret.size), secret)
        assertFalse(model.busy)
    }

    @Test
    fun aCreatedVaultUnlocksTheSessionAndShowsTheKit() {
        val model = model().created()
        assertEquals(SetupStep.Kit, model.step)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.kit)
        assertTrue(model.inspected)
        assertTrue(sessions.isUnlocked())
        assertFalse(created().setupComplete)
        assertFalse(created().locked)
    }

    @Test
    fun aPolicyFailureNamesTheRuleAndKeepsTheFormOpen() {
        for (rule in PolicyRule.entries) {
            engine.createFailure = VaultException(VaultErrorKind.PolicyFailed, rule = rule)
            val model = model()
            model.start()
            val secret = bytes()
            model.create(secret, bytes())
            scheduler.settle()
            assertEquals(SetupProblem.Policy(rule), model.problem)
            assertEquals(SetupStep.Create, model.step)
            assertFalse(model.busy)
            assertNull(model.kit)
            assertArrayEquals(ByteArray(secret.size), secret)
            model.release()
        }
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun anExistingVaultAndOtherFailuresAreReportedPlainly() {
        val model = model()
        model.start()
        engine.createFailure = VaultException(VaultErrorKind.DestinationExists)
        model.create(bytes(), bytes())
        scheduler.settle()
        assertEquals(SetupProblem.Vault(VaultErrorKind.DestinationExists), model.problem)
        engine.createFailure = VaultException(VaultErrorKind.InvalidInput)
        model.create(bytes(), bytes())
        scheduler.settle()
        assertEquals(SetupProblem.PasswordTooLong, model.problem)
        engine.createFailure = VaultException(VaultErrorKind.StorageFailed, IOException())
        model.create(bytes(), bytes())
        scheduler.settle()
        assertEquals(SetupProblem.Vault(VaultErrorKind.StorageFailed), model.problem)
        assertEquals(SetupStep.Create, model.step)
    }

    @Test
    fun aSecondCreateWhileOneIsRunningIsIgnored() {
        val model = model()
        model.start()
        model.create(bytes(), bytes())
        val again = bytes()
        model.create(again, bytes())
        assertArrayEquals(ByteArray(again.size), again)
        scheduler.settle()
        assertEquals(1, engine.creations.size)
    }

    @Test
    fun continuingFromTheKitChoosesTwoDifferentGroupsInOrder() {
        for (seed in 0 until 200) {
            val model = model(seed).confirming()
            val groups = model.confirmGroups
            assertEquals(2, groups.size)
            assertTrue(groups[0] < groups[1])
            assertTrue(groups.all { it in 0 until KIT_GROUPS })
            model.release()
            sessions.lock()
        }
    }

    @Test
    fun backFromTheConfirmationReturnsToTheSameKit() {
        val model = model().confirming()
        assertEquals(SetupStep.Confirm, model.step)
        val kit = model.kit
        assertTrue(model.back())
        assertEquals(SetupStep.Kit, model.step)
        assertArrayEquals(SETUP_KIT.toByteArray(), kit)
        assertTrue(model.kit === kit)
        model.continueFromKit()
        assertEquals(SetupStep.Confirm, model.step)
    }

    @Test
    fun backOnTheKitAndDoneStepsIsConsumedAndChangesNothing() {
        val model = model().created()
        assertTrue(model.back())
        assertEquals(SetupStep.Kit, model.step)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.kit)
    }

    @Test
    fun wrongGroupsAreRefusedAndTheBuffersWiped() {
        val model = model().confirming()
        val first = bytes("AAAAA")
        val second = bytes("BBBBB")
        model.verify(first, second)
        assertEquals(SetupProblem.GroupsDiffer, model.problem)
        assertArrayEquals(ByteArray(5), first)
        assertArrayEquals(ByteArray(5), second)
        scheduler.settle()
        assertTrue(created().completedWith.isEmpty())
        assertEquals(SetupStep.Confirm, model.step)
    }

    @Test
    fun theFifthWrongAttemptAsksThePersonToLookAtTheKitAgain() {
        val model = model().confirming()
        repeat(MAX_VERIFY_ATTEMPTS - 1) {
            model.verify(bytes("AAAAA"), bytes("BBBBB"))
            assertEquals(SetupProblem.GroupsDiffer, model.problem)
        }
        model.verify(bytes("AAAAA"), bytes("BBBBB"))
        assertEquals(SetupProblem.GroupsStillDiffer, model.problem)
    }

    @Test
    fun theRightGroupsCompleteSetupThroughTheCoreAndWipeTheKit() {
        val model = model().confirming()
        val kit = model.kit!!
        val groups = model.confirmGroups
        val first = groupOf(SETUP_KIT, groups[0]).decapitalised()
        val second = " ${String(groupOf(SETUP_KIT, groups[1]))} ".toByteArray()
        model.verify(first, second)
        assertTrue(model.busy)
        assertTrue(created().completedWith.isEmpty())
        scheduler.settle()
        assertEquals(SetupStep.Done, model.step)
        assertEquals(1, created().completedWith.size)
        assertTrue(created().setupComplete)
        assertArrayEquals(ByteArray(kit.size), kit)
        assertNull(model.kit)
        assertArrayEquals(ByteArray(5), first)
        assertArrayEquals(ByteArray(second.size), second)
        assertFalse(model.busy)
    }

    private fun ByteArray.decapitalised(): ByteArray = String(this).lowercase().toByteArray()

    private fun SetupViewModel.verifiedForSync(): SetupViewModel {
        startForSync()
        name.setTextAndPlaceCursorAtEnd("Ignored name")
        create(bytes(), bytes())
        scheduler.settle()
        continueFromKit()
        val groups = confirmGroups
        verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.settle()
        return this
    }

    @Test
    fun settingUpForSyncHandsTheVerifiedKitToSyncOnceInsteadOfShowingDone() {
        val model = model().verifiedForSync()
        assertEquals(Copy.DEFAULT_VAULT_NAME, engine.creations.single().name)
        assertTrue(created().setupComplete)
        assertNull(model.step)
        assertNull(model.kit)
        assertTrue(model.syncKitWaiting)
        assertFalse(model.forSync)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.takeSyncKit())
        assertFalse(model.syncKitWaiting)
        assertNull(model.takeSyncKit())
    }

    @Test
    fun lockingBeforeSyncTakesTheKitWipesIt() {
        val model = model().verifiedForSync()
        sessions.lock()
        assertFalse(model.syncKitWaiting)
        assertNull(model.takeSyncKit())
    }

    @Test
    fun anOrdinarySetupAfterASyncAttemptStillEndsOnDone() {
        val model = model()
        model.startForSync()
        assertTrue(model.back())
        val finished = model.confirming()
        val groups = finished.confirmGroups
        finished.verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.settle()
        assertEquals(SetupStep.Done, finished.step)
        assertFalse(finished.syncKitWaiting)
        assertNull(finished.takeSyncKit())
    }

    @Test
    fun theKitHandedToTheCoreIsACopyThatIsWipedAfterTheCall() {
        val model = model().confirming()
        val groups = model.confirmGroups
        model.verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.settle()
        val handed = created().completedWith.single()
        assertArrayEquals(ByteArray(handed.size), handed)
    }

    @Test
    fun theCoreRefusingTheKitKeepsThePersonOnTheConfirmation() {
        val model = model().confirming()
        created().completeFailure = VaultException(VaultErrorKind.WrongRecoveryKit)
        val groups = model.confirmGroups
        model.verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.settle()
        assertEquals(SetupProblem.Vault(VaultErrorKind.WrongRecoveryKit), model.problem)
        assertEquals(SetupStep.Confirm, model.step)
        assertFalse(created().setupComplete)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.kit)
    }

    @Test
    fun finishingLeavesTheSetupFlowOnlyFromTheDoneStep() {
        val model = model().confirming()
        model.finish()
        assertEquals(SetupStep.Confirm, model.step)
        val groups = model.confirmGroups
        model.verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.settle()
        model.finish()
        assertNull(model.step)
        assertTrue(sessions.isUnlocked())
    }

    @Test
    fun lockingOnTheKitScreenWipesTheKitAndLeavesTheFlow() {
        val model = model().created()
        val kit = model.kit!!
        sessions.lock()
        assertArrayEquals(ByteArray(kit.size), kit)
        assertNull(model.kit)
        assertNull(model.step)
        assertFalse(model.inspected)
        assertTrue(created().locked)
    }

    @Test
    fun lockingOnTheConfirmationWipesTheKitAndForgetsTheGroups() {
        val model = model().confirming()
        val kit = model.kit!!
        sessions.lock()
        assertArrayEquals(ByteArray(kit.size), kit)
        assertNull(model.step)
        assertTrue(model.confirmGroups.isEmpty())
        model.verify(bytes("AAAAA"), bytes("BBBBB"))
        assertNull(model.problem)
    }

    @Test
    fun lockingWhileTheVaultIsBeingCreatedDiscardsTheResultAndItsKit() {
        val model = model()
        model.start()
        model.create(bytes(), bytes())
        scheduler.runBackground()
        sessions.lock()
        scheduler.settle()
        assertNull(model.kit)
        assertNull(model.step)
        assertFalse(sessions.isUnlocked())
        assertTrue(created().locked)
        assertTrue(created().closed)
    }

    @Test
    fun lockingWhileTheKitIsBeingVerifiedNeverReachesDone() {
        val model = model().confirming()
        val groups = model.confirmGroups
        model.verify(groupOf(SETUP_KIT, groups[0]), groupOf(SETUP_KIT, groups[1]))
        scheduler.runBackground()
        sessions.lock()
        scheduler.settle()
        assertNull(model.step)
        assertNull(model.kit)
        assertFalse(model.busy)
    }

    @Test
    fun releasingTheModelWipesTheKitAndStopsListening() {
        val model = model().created()
        val kit = model.kit!!
        model.release()
        assertArrayEquals(ByteArray(kit.size), kit)
        assertEquals(1, scheduler.shutdowns)
        model.start()
        assertNull(model.step)
    }

    @Test
    fun savingTheKitWritesTheDesktopTextAndWipesTheCopy() {
        val model = model().created()
        var written: ByteArray? = null
        var snapshot: String? = null
        model.saveKit {
            written = it
            snapshot = String(it)
        }
        assertNull(written)
        scheduler.settle()
        assertTrue(model.kitSaved)
        assertNull(model.problem)
        assertTrue(snapshot!!.startsWith("Sesame recovery kit\n\n$SETUP_KIT\n\nKeep this file"))
        assertArrayEquals(ByteArray(written!!.size), written)
    }

    @Test
    fun aFailedSaveIsReportedAndTheKitStaysOnScreen() {
        val model = model().created()
        model.saveKit { throw IOException() }
        scheduler.settle()
        assertFalse(model.kitSaved)
        assertEquals(SetupProblem.SaveFailed, model.problem)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.kit)
        model.saveKitFailed()
        assertEquals(SetupProblem.SaveFailed, model.problem)
    }

    @Test
    fun aCompleteVaultIsInspectedOnceAndNeverEntersSetup() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val model = model()
        model.inspect()
        model.inspect()
        scheduler.settle()
        assertTrue(model.inspected)
        assertNull(model.step)
        assertEquals(0, engine.sessions.single().resumeCalls)
    }

    @Test
    fun anIncompleteVaultAtUnlockRoutesToResumeWithANewKit() {
        engine.unlockedSetupComplete = false
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val model = model()
        model.inspect()
        assertFalse(model.inspected)
        scheduler.settle()
        assertEquals(SetupStep.Kit, model.step)
        assertArrayEquals(RESUMED_KIT.toByteArray(), model.kit)
        assertTrue(model.inspected)
        model.continueFromKit()
        val groups = model.confirmGroups
        model.verify(groupOf(RESUMED_KIT, groups[0]), groupOf(RESUMED_KIT, groups[1]))
        scheduler.settle()
        assertEquals(SetupStep.Done, model.step)
        assertTrue(engine.sessions.single().setupComplete)
    }

    @Test
    fun anUnfinishedVaultThatHoldsDataIsNeverTreatedAsComplete() {
        engine.unlockedSetupComplete = false
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        engine.sessions.single().resumeFailure = VaultException(VaultErrorKind.SetupNotResumable)
        val model = model()
        model.inspect()
        scheduler.settle()
        assertEquals(SetupStep.Stuck, model.step)
        assertEquals(SetupProblem.Vault(VaultErrorKind.SetupNotResumable), model.problem)
        assertTrue(model.back())
        assertEquals(SetupStep.Stuck, model.step)
        model.lock()
        assertNull(model.step)
        assertFalse(sessions.isUnlocked())
    }

    @Test
    fun retryingAStuckVaultChecksItAgain() {
        engine.unlockedSetupComplete = false
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val session = engine.sessions.single()
        session.resumeFailure = VaultException(VaultErrorKind.StorageFailed)
        val model = model()
        model.inspect()
        scheduler.settle()
        assertEquals(SetupStep.Stuck, model.step)
        session.resumeFailure = null
        model.retry()
        assertNull(model.step)
        model.inspect()
        scheduler.settle()
        assertEquals(SetupStep.Kit, model.step)
    }

    @Test
    fun lockingBeforeTheInspectionFinishesLeavesNothingBehind() {
        engine.unlockedSetupComplete = false
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val model = model()
        model.inspect()
        scheduler.runBackground()
        sessions.lock()
        scheduler.settle()
        assertNull(model.step)
        assertNull(model.kit)
        assertFalse(model.inspected)
    }

    @Test
    fun readingTheKitAloudIsOffByDefaultAndOnlyOnTheKitStep() {
        val model = model()
        assertFalse(model.kitReadable)
        model.readKitAloud()
        assertFalse(model.kitReadable)
        model.created()
        assertFalse(model.kitReadable)
        model.readKitAloud()
        assertTrue(model.kitReadable)
        model.stopReadingKit()
        assertFalse(model.kitReadable)
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun readingTheKitAloudEndsAfterTwoMinutes() {
        val model = model().created()
        model.readKitAloud()
        scheduler.advance(SCREEN_READER_KIT_MS - 1)
        assertTrue(model.kitReadable)
        scheduler.advance(1)
        assertFalse(model.kitReadable)
        assertEquals(SetupStep.Kit, model.step)
        assertArrayEquals(SETUP_KIT.toByteArray(), model.kit)
    }

    @Test
    fun turningItOnAgainRestartsTheTwoMinutes() {
        val model = model().created()
        model.readKitAloud()
        scheduler.advance(SCREEN_READER_KIT_MS - 1_000)
        model.readKitAloud()
        scheduler.advance(SCREEN_READER_KIT_MS - 1)
        assertTrue(model.kitReadable)
        scheduler.advance(1)
        assertFalse(model.kitReadable)
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun leavingTheKitScreenEndsReadingAloudAndItsTimer() {
        val model = model().created()
        model.readKitAloud()
        model.continueFromKit()
        assertFalse(model.kitReadable)
        assertEquals(0, scheduler.pendingDelayed())
        model.back()
        assertFalse(model.kitReadable)
    }

    @Test
    fun lockingAndReleasingEndReadingAloud() {
        val first = model().created()
        first.readKitAloud()
        sessions.lock()
        assertFalse(first.kitReadable)
        assertEquals(0, scheduler.pendingDelayed())
        val second = model(2).created()
        second.readKitAloud()
        second.release()
        assertFalse(second.kitReadable)
        assertEquals(0, scheduler.pendingDelayed())
    }
}
