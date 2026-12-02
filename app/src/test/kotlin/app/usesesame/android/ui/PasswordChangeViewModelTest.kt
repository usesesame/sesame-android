package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.PolicyResult
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.ROTATED_KIT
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PasswordChangeViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private val newPassword = "fictional-heron-lantern-77"
    private lateinit var model: PasswordChangeViewModel

    @Before
    fun setUp() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = PasswordChangeViewModel(
            VaultRepository(folder.root.resolve("vault"), engine),
            sessions,
            scheduler,
            Random(1),
        )
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun bytes(text: String) = text.toByteArray()

    private fun enterCredentials(
        kit: String = SETUP_KIT,
        password: String = "",
    ) {
        model.continueFromCredentials(bytes(password), bytes(kit))
    }

    private fun reachNewPassword() {
        enterCredentials()
        assertEquals(PasswordChangeStep.NewPassword, model.step)
    }

    private fun submit(password: String = newPassword, confirmation: String = password) {
        model.submit(bytes(password), bytes(confirmation))
        scheduler.settle()
    }

    private fun reachKit() {
        reachNewPassword()
        submit()
        assertEquals(PasswordChangeStep.Kit, model.step)
    }

    private fun reachConfirm() {
        reachKit()
        model.continueFromKit()
        assertEquals(PasswordChangeStep.Confirm, model.step)
    }

    private fun groupBytes(kit: String, position: Int) = kit.split('-')[position].toByteArray()

    private fun confirmCorrectly() {
        val groups = model.confirmGroups
        model.verify(groupBytes(ROTATED_KIT, groups[0]), groupBytes(ROTATED_KIT, groups[1]))
    }

    private fun assertWiped(array: ByteArray?) {
        assertTrue(array != null && array.isNotEmpty())
        assertArrayEquals(ByteArray(array!!.size), array)
    }

    @Test
    fun recoveryUnlockKeepsRouteUntilLockAndWipesKit() {
        val kit = SETUP_KIT.toByteArray()
        model.beginRecovery(kit)
        assertTrue(model.recoveryUnlockFlow)
        assertEquals(PasswordChangeStep.NewPassword, model.step)
        sessions.lock()
        scheduler.settle()
        assertFalse(model.recoveryUnlockFlow)
        assertArrayEquals(ByteArray(kit.size), kit)
    }

    @Test
    fun deferredLockResetRunsBeforeNewRecoveryContinuation() {
        scheduler.deferMain = true
        sessions.lock()
        val epoch = sessions.unlockRecovery("/vault/vault.sesame", SETUP_KIT.toByteArray())
        scheduler.runOnMain {
            sessions.withSessionAtEpoch(epoch) { model.beginRecovery(SETUP_KIT.toByteArray()) }
        }
        scheduler.runMain()
        assertTrue(model.recoveryUnlockFlow)
        assertEquals(PasswordChangeStep.NewPassword, model.step)
    }

    @Test
    fun replacementKitIsWipedOnLock() {
        val kit = ROTATED_KIT.toByteArray()
        model.acceptReplacement(app.usesesame.android.vault.ChangedMasterPassword(kit, 0u))
        assertEquals(PasswordChangeStep.Kit, model.step)
        assertTrue(model.replacement)
        sessions.lock()
        scheduler.settle()
        assertArrayEquals(ByteArray(kit.size), kit)
        assertNull(model.kit)
    }

    @Test
    fun theFlowStartsOnTheCredentialsStep() {
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertFalse(model.busy)
        assertNull(model.problem)
        assertNull(model.kit)
    }

    @Test
    fun aMissingKitIsRefusedAndBothBuffersAreWiped() {
        val password = bytes("fictional-otter-meadow-42")
        val kit = bytes("   ")
        model.continueFromCredentials(password, kit)
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertEquals(PasswordChangeProblem.Vault(VaultErrorKind.RecoveryKitRequired), model.problem)
        assertEquals(
            Copy.errorMessage(VaultErrorKind.RecoveryKitRequired),
            PasswordChangeCopy.problem(model.problem!!),
        )
        assertWiped(password)
        assertWiped(kit)
        scheduler.settle()
        assertTrue(session().changeCalls.isEmpty())
    }

    @Test
    fun continuingMovesToTheNewPasswordStepAndSendsNothing() {
        reachNewPassword()
        scheduler.settle()
        assertTrue(session().changeCalls.isEmpty())
        assertNull(model.problem)
    }

    @Test
    fun aSuccessfulChangeWipesEveryArrayPassedToTheHandleAndShowsTheNewKit() {
        enterCredentials(password = "correct horse")
        submit()
        val call = session().changeCalls.single()
        assertArrayEquals(bytes("correct horse"), call.currentPasswordCopy)
        assertArrayEquals(bytes(SETUP_KIT), call.recoveryKitCopy)
        assertArrayEquals(bytes(newPassword), call.newPasswordCopy)
        assertWiped(call.currentPassword)
        assertWiped(call.recoveryKit)
        assertWiped(call.newPassword)
        assertEquals(PasswordChangeStep.Kit, model.step)
        assertArrayEquals(bytes(ROTATED_KIT), model.kit)
        assertFalse(model.busy)
        assertNull(model.problem)
    }

    @Test
    fun theSessionStaysUnlockedAfterAChange() {
        reachKit()
        assertTrue(sessions.isUnlocked())
        assertFalse(session().locked)
        assertEquals(0, session().lockCalls)
    }

    @Test
    fun aBlankCurrentPasswordIsSentAsNone() {
        reachNewPassword()
        submit()
        assertNull(session().changeCalls.single().currentPasswordCopy)
    }

    @Test
    fun aFailedChangeWipesEveryArrayPassedToTheHandle() {
        session().changeFailure = VaultException(VaultErrorKind.StorageFailed)
        enterCredentials(password = "correct horse")
        submit()
        val call = session().changeCalls.single()
        assertWiped(call.currentPassword)
        assertWiped(call.recoveryKit)
        assertWiped(call.newPassword)
        assertEquals(PasswordChangeStep.NewPassword, model.step)
    }

    @Test
    fun theChangeRunsOffTheCallingThread() {
        reachNewPassword()
        model.submit(bytes(newPassword), bytes(newPassword))
        assertTrue(model.busy)
        assertTrue(session().changeCalls.isEmpty())
        scheduler.settle()
        assertEquals(1, session().changeCalls.size)
        assertFalse(model.busy)
    }

    @Test
    fun differentNewPasswordsSendNothingAndWipeBothBuffers() {
        reachNewPassword()
        val first = bytes(newPassword)
        val second = bytes("fictional-heron-lantern-78")
        model.submit(first, second)
        scheduler.settle()
        assertEquals(PasswordChangeProblem.PasswordsDiffer, model.problem)
        assertEquals("Those new passwords do not match.", PasswordChangeCopy.problem(model.problem!!))
        assertWiped(first)
        assertWiped(second)
        assertTrue(session().changeCalls.isEmpty())
        assertEquals(PasswordChangeStep.NewPassword, model.step)
        assertFalse(model.busy)
    }

    @Test
    fun anEmptyNewPasswordIsRefusedWithoutSendingIt() {
        reachNewPassword()
        submit("", "")
        assertEquals(PasswordChangeProblem.Policy(PolicyRule.TooShort), model.problem)
        assertTrue(session().changeCalls.isEmpty())
    }

    @Test
    fun aNewPasswordTheCoreCannotReadStaysOnItsStepAndKeepsTheCredentials() {
        reachNewPassword()
        engine.policyFailure = VaultException(VaultErrorKind.InvalidInput)
        val long = bytes("a".repeat(4097))
        model.submit(long, bytes("a".repeat(4097)))
        scheduler.settle()
        assertEquals(PasswordChangeStep.NewPassword, model.step)
        assertEquals(PasswordChangeProblem.PasswordTooLong, model.problem)
        assertEquals(PasswordChangeCopy.NEW_PASSWORD_TOO_LONG, PasswordChangeCopy.problem(model.problem!!))
        assertTrue(session().changeCalls.isEmpty())
        assertWiped(long)
        assertWiped(engine.policyCalls.single())
        assertFalse(model.busy)
        engine.policyFailure = null
        submit()
        assertEquals(PasswordChangeStep.Kit, model.step)
        assertArrayEquals(bytes(SETUP_KIT), session().changeCalls.single().recoveryKitCopy)
    }

    @Test
    fun wrongCredentialsReturnToTheFirstStepWithTheirMessageAndEmptyTheSecrets() {
        val expected = mapOf(
            VaultErrorKind.WrongRecoveryKit to "That recovery kit is not correct.",
            VaultErrorKind.PasswordIncorrect to "Your current master password is not correct.",
            VaultErrorKind.PresenceCooldown to "Too many attempts. Wait a moment and try again.",
            VaultErrorKind.RecoveryKitRequired to "Enter your recovery kit to change the master password.",
            VaultErrorKind.CurrentPasswordRequired to "Enter your current master password to change it.",
            VaultErrorKind.InvalidInput to PasswordChangeCopy.INPUT_UNREADABLE,
        )
        for ((kind, message) in expected) {
            session().changeFailure = VaultException(kind)
            val kit = bytes(SETUP_KIT)
            model.continueFromCredentials(bytes("correct horse"), kit)
            submit()
            assertEquals(kind.name, PasswordChangeStep.Credentials, model.step)
            assertEquals(kind.name, PasswordChangeProblem.Vault(kind), model.problem)
            assertEquals(kind.name, message, PasswordChangeCopy.problem(model.problem!!))
            assertWiped(kit)
            assertFalse(model.busy)
        }
    }

    @Test
    fun aWrongKitFromTheVaultReturnsToTheFirstStep() {
        enterCredentials(kit = "AAAAA-AAAAA-AAAAA-AAAAA-AAAAA")
        submit()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertEquals(PasswordChangeProblem.Vault(VaultErrorKind.WrongRecoveryKit), model.problem)
    }

    @Test
    fun aWrongCurrentPasswordFromTheVaultReturnsToTheFirstStep() {
        enterCredentials(password = "not the password")
        submit()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertEquals(PasswordChangeProblem.Vault(VaultErrorKind.PasswordIncorrect), model.problem)
    }

    @Test
    fun retryingAfterACredentialErrorNeedsFreshCredentials() {
        session().changeFailure = VaultException(VaultErrorKind.WrongRecoveryKit)
        reachNewPassword()
        submit()
        session().changeFailure = null
        model.submit(bytes(newPassword), bytes(newPassword))
        scheduler.settle()
        assertEquals(1, session().changeCalls.size)
        assertEquals(PasswordChangeStep.Credentials, model.step)
        enterCredentials()
        submit()
        assertEquals(PasswordChangeStep.Kit, model.step)
        assertEquals(2, session().changeCalls.size)
    }

    @Test
    fun aPolicyFailureStaysOnTheNewPasswordStepWithItsRuleMessage() {
        for (rule in PolicyRule.entries) {
            session().changeFailure = VaultException(VaultErrorKind.PolicyFailed, rule = rule)
            if (model.step == PasswordChangeStep.Credentials) reachNewPassword()
            submit()
            assertEquals(PasswordChangeStep.NewPassword, model.step)
            assertEquals(PasswordChangeProblem.Policy(rule), model.problem)
            assertEquals(Copy.policyMessage(rule), PasswordChangeCopy.problem(model.problem!!))
            assertFalse(model.busy)
        }
        session().changeFailure = null
        submit()
        assertEquals(PasswordChangeStep.Kit, model.step)
    }

    @Test
    fun aStorageFailureStaysOnTheNewPasswordStep() {
        session().changeFailure = VaultException(VaultErrorKind.StorageFailed)
        reachNewPassword()
        submit()
        assertEquals(PasswordChangeStep.NewPassword, model.step)
        assertEquals(
            Copy.errorMessage(VaultErrorKind.StorageFailed),
            PasswordChangeCopy.problem(model.problem!!),
        )
    }

    @Test
    fun aLockedErrorShowsNothingAndWaitsForTheLockReset() {
        session().changeFailure = VaultException(VaultErrorKind.Locked)
        reachNewPassword()
        submit()
        assertNull(model.problem)
        assertFalse(model.busy)
    }

    @Test
    fun theKitIsSavedThroughTheWriterAndAFailedSaveSaysSo() {
        reachKit()
        var written: ByteArray? = null
        model.saveKit { written = it.copyOf() }
        scheduler.settle()
        assertTrue(model.kitSaved)
        assertArrayEquals(KitFile.bytes(bytes(ROTATED_KIT)), written)
        model.saveKit { throw IOException() }
        scheduler.settle()
        assertFalse(model.kitSaved)
        assertEquals(PasswordChangeProblem.SaveFailed, model.problem)
        model.saveKit { }
        scheduler.settle()
        assertTrue(model.kitSaved)
        assertNull(model.problem)
    }

    @Test
    fun aCancelledPickerReportsASaveFailure() {
        reachKit()
        model.saveKitFailed()
        assertEquals(PasswordChangeProblem.SaveFailed, model.problem)
    }

    @Test
    fun theKitCanBeReadAloudForTwoMinutesOnly() {
        reachKit()
        assertFalse(model.kitReadable)
        model.readKitAloud()
        assertTrue(model.kitReadable)
        scheduler.advance(SCREEN_READER_KIT_MS - 1)
        assertTrue(model.kitReadable)
        scheduler.advance(1)
        assertFalse(model.kitReadable)
    }

    @Test
    fun continuingFromTheKitAsksForTwoDifferentGroups() {
        reachConfirm()
        assertEquals(2, model.confirmGroups.size)
        assertTrue(model.confirmGroups[0] < model.confirmGroups[1])
        assertTrue(model.confirmGroups.all { it in 0 until KIT_GROUPS })
    }

    @Test
    fun aWrongConfirmationIsRefusedAndTheKitIsKept() {
        reachConfirm()
        val first = bytes("WRONG")
        val second = bytes("WRONG")
        model.verify(first, second)
        assertEquals(PasswordChangeStep.Confirm, model.step)
        assertEquals(PasswordChangeProblem.GroupsDiffer, model.problem)
        assertWiped(first)
        assertWiped(second)
        assertArrayEquals(bytes(ROTATED_KIT), model.kit)
    }

    @Test
    fun repeatedWrongConfirmationsAskTheUserToLookAtTheWrittenKit() {
        reachConfirm()
        repeat(MAX_VERIFY_ATTEMPTS) { model.verify(bytes("WRONG"), bytes("WRONG")) }
        assertEquals(PasswordChangeProblem.GroupsStillDiffer, model.problem)
        assertEquals(PasswordChangeStep.Confirm, model.step)
    }

    @Test
    fun theRightGroupsFinishTheChangeAndWipeTheKit() {
        reachConfirm()
        val shown = model.kit!!
        confirmCorrectly()
        assertEquals(PasswordChangeStep.Done, model.step)
        assertNull(model.kit)
        assertWiped(shown)
        assertNull(model.problem)
        assertTrue(model.confirmGroups.isEmpty())
    }

    @Test
    fun typedGroupsAreAcceptedInLowerCaseWithSpaces() {
        reachConfirm()
        val groups = model.confirmGroups
        model.verify(
            bytes(" " + ROTATED_KIT.split('-')[groups[0]].lowercase() + " "),
            bytes(ROTATED_KIT.split('-')[groups[1]].lowercase()),
        )
        assertEquals(PasswordChangeStep.Done, model.step)
    }

    @Test
    fun theDoneStateReportsSafetyCopiesThatCouldNotBeRemoved() {
        session().safetyCopiesRemaining = 2u
        reachConfirm()
        confirmCorrectly()
        assertEquals(2u, model.safetyCopiesRemaining)
        assertTrue(PasswordChangeCopy.leftoverCopies(2u)!!.contains("2 safety copies"))
        assertTrue(PasswordChangeCopy.leftoverCopies(1u)!!.contains("1 safety copy"))
        assertNull(PasswordChangeCopy.leftoverCopies(0u))
    }

    @Test
    fun unknownSafetyCopyStatusShowsAWarning() {
        session().safetyCopiesRemaining = null
        reachConfirm()
        confirmCorrectly()
        assertNull(model.safetyCopiesRemaining)
        assertEquals(
            "Sesame could not check whether it removed the safety copies on this phone. Any remaining copies may still open with your old master password.",
            PasswordChangeCopy.leftoverCopies(model.safetyCopiesRemaining),
        )
    }

    @Test
    fun backStepsThroughTheFlowAndNeverLeavesTheKitStep() {
        assertFalse(model.back())
        reachNewPassword()
        assertTrue(model.back())
        assertEquals(PasswordChangeStep.Credentials, model.step)
        reachKit()
        assertTrue(model.back())
        assertEquals(PasswordChangeStep.Kit, model.step)
        model.continueFromKit()
        assertTrue(model.back())
        assertEquals(PasswordChangeStep.Kit, model.step)
        model.continueFromKit()
        confirmCorrectly()
        assertFalse(model.back())
    }

    @Test
    fun goingBackFromTheNewPasswordStepWipesTheHeldCredentials() {
        val kit = bytes(SETUP_KIT)
        model.continueFromCredentials(bytes("correct horse"), kit)
        model.back()
        assertWiped(kit)
        enterCredentials()
        submit()
        assertArrayEquals(bytes(SETUP_KIT), session().changeCalls.single().recoveryKitCopy)
    }

    @Test
    fun lockingWipesTheKitAndResetsTheFlow() {
        reachKit()
        val shown = model.kit!!
        model.readKitAloud()
        sessions.lock()
        assertNull(model.kit)
        assertWiped(shown)
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertFalse(model.kitReadable)
        assertFalse(model.kitSaved)
        assertTrue(model.confirmGroups.isEmpty())
        assertEquals(0u, model.safetyCopiesRemaining)
    }

    @Test
    fun lockingWhileCheckingTheKitResetsTheFlow() {
        reachConfirm()
        sessions.lock()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertNull(model.kit)
        assertTrue(model.confirmGroups.isEmpty())
    }

    @Test
    fun lockingOnTheNewPasswordStepWipesTheHeldCredentials() {
        val kit = bytes(SETUP_KIT)
        model.continueFromCredentials(bytes("correct horse"), kit)
        sessions.lock()
        assertWiped(kit)
        assertEquals(PasswordChangeStep.Credentials, model.step)
    }

    @Test
    fun aResultThatArrivesAfterLockIsIgnoredAndItsKitIsWiped() {
        scheduler.deferMain = true
        reachNewPassword()
        model.submit(bytes(newPassword), bytes(newPassword))
        scheduler.runBackground()
        val returned = session().returnedKits.single()
        scheduler.deferMain = false
        sessions.lock()
        scheduler.runMain()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertNull(model.kit)
        assertFalse(model.busy)
        assertWiped(returned)
    }

    @Test
    fun aResultThatArrivesAfterLeavingIsIgnoredAndItsKitIsWiped() {
        scheduler.deferMain = true
        reachNewPassword()
        model.submit(bytes(newPassword), bytes(newPassword))
        scheduler.runBackground()
        val returned = session().returnedKits.single()
        model.leave()
        scheduler.runMain()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertNull(model.kit)
        assertWiped(returned)
    }

    @Test
    fun queuedChangeDoesNotRunAfterLockAndUnlock() {
        reachNewPassword()
        model.submit(bytes(newPassword), bytes(newPassword))
        sessions.lock()
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        scheduler.settle()
        assertTrue(engine.sessions.all { it.changeCalls.isEmpty() })
    }

    @Test
    fun queuedChangeDoesNotRunAfterLeaving() {
        reachNewPassword()
        model.submit(bytes(newPassword), bytes(newPassword))
        model.leave()
        scheduler.settle()
        assertTrue(session().changeCalls.isEmpty())
    }

    @Test
    fun submittingAfterLockSendsNothing() {
        reachNewPassword()
        sessions.lock()
        assertEquals(PasswordChangeStep.Credentials, model.step)
        model.submit(bytes(newPassword), bytes(newPassword))
        scheduler.settle()
        assertTrue(session().changeCalls.isEmpty())
        assertEquals(PasswordChangeStep.Credentials, model.step)
    }

    @Test
    fun releaseWipesEverythingAndStopsListening() {
        reachKit()
        val shown = model.kit!!
        model.release()
        assertWiped(shown)
        assertNull(model.kit)
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertEquals(1, scheduler.shutdowns)
        model.continueFromCredentials(bytes(""), bytes(SETUP_KIT))
        assertEquals(PasswordChangeStep.Credentials, model.step)
    }

    @Test
    fun releasingOnTheNewPasswordStepWipesTheHeldCredentials() {
        val kit = bytes(SETUP_KIT)
        val password = bytes("correct horse")
        model.continueFromCredentials(password, kit)
        model.release()
        assertWiped(kit)
        assertWiped(password)
    }

    @Test
    fun leavingResetsTheFlowForTheNextVisit() {
        reachKit()
        val shown = model.kit!!
        model.leave()
        assertWiped(shown)
        assertEquals(PasswordChangeStep.Credentials, model.step)
        assertNull(model.problem)
        reachNewPassword()
    }

    @Test
    fun theLivePolicyCheckShowsTheFailedRuleAndWipesItsCopy() {
        engine.policy = PolicyResult(false, PolicyRule.TooShort)
        reachNewPassword()
        val typed = bytes("short")
        model.checkNewPassword(typed)
        scheduler.settle()
        assertEquals(PolicyRule.TooShort, model.livePolicy)
        assertWiped(typed)
        assertWiped(engine.policyCalls.single())
    }

    @Test
    fun theLivePolicyCheckClearsWhenThePasswordPasses() {
        engine.policy = PolicyResult(false, PolicyRule.TooWeak)
        reachNewPassword()
        model.checkNewPassword(bytes("password-one"))
        scheduler.settle()
        assertEquals(PolicyRule.TooWeak, model.livePolicy)
        engine.policy = PolicyResult(true, null)
        model.checkNewPassword(bytes(newPassword))
        scheduler.settle()
        assertNull(model.livePolicy)
    }

    @Test
    fun anEmptyFieldClearsTheLivePolicyWithoutAskingRust() {
        engine.policy = PolicyResult(false, PolicyRule.TooShort)
        reachNewPassword()
        model.checkNewPassword(bytes("short"))
        scheduler.settle()
        model.checkNewPassword(ByteArray(0))
        assertNull(model.livePolicy)
        scheduler.settle()
        assertEquals(1, engine.policyCalls.size)
    }

    @Test
    fun aStaleLivePolicyResultIsIgnored() {
        engine.policy = PolicyResult(false, PolicyRule.TooShort)
        scheduler.deferMain = true
        reachNewPassword()
        model.checkNewPassword(bytes("short"))
        scheduler.runBackground()
        model.checkNewPassword(ByteArray(0))
        scheduler.runMain()
        assertNull(model.livePolicy)
    }

    @Test
    fun aLivePolicyResultThatArrivesAfterLockIsIgnored() {
        engine.policy = PolicyResult(false, PolicyRule.TooShort)
        scheduler.deferMain = true
        reachNewPassword()
        model.checkNewPassword(bytes("short"))
        scheduler.runBackground()
        scheduler.deferMain = false
        sessions.lock()
        scheduler.runMain()
        assertNull(model.livePolicy)
    }

    @Test
    fun everyMessageIsAPlainSentence() {
        val problems = listOf(
            PasswordChangeProblem.PasswordsDiffer,
            PasswordChangeProblem.PasswordTooLong,
            PasswordChangeProblem.GroupsDiffer,
            PasswordChangeProblem.GroupsStillDiffer,
            PasswordChangeProblem.SaveFailed,
        ) + PolicyRule.entries.map { PasswordChangeProblem.Policy(it) } +
            VaultErrorKind.entries.map { PasswordChangeProblem.Vault(it) }
        val messages = problems.map(PasswordChangeCopy::problem) + listOfNotNull(
            PasswordChangeCopy.EXPLANATION,
            PasswordChangeCopy.CURRENT_PASSWORD_NOTE,
            PasswordChangeCopy.RECOVERY_KIT_NOTE,
            PasswordChangeCopy.NEW_PASSWORD_HINT,
            PasswordChangeCopy.KIT_BODY,
            PasswordChangeCopy.DONE_BODY,
            PasswordChangeCopy.EXPLANATION_IN_SYNC,
            PasswordChangeCopy.leftoverCopies(null),
            PasswordChangeCopy.leftoverCopies(1u),
            PasswordChangeCopy.leftoverCopies(3u),
        )
        messages.forEach {
            assertTrue(it, it.endsWith("."))
            assertFalse(it, it.contains("!") || it.contains("—") || it.contains("–"))
            assertFalse(it, it.contains("(") || it.contains(")"))
        }
    }

    private fun modelInSync(inSync: () -> Boolean) = PasswordChangeViewModel(
        VaultRepository(folder.root.resolve("vault"), engine),
        sessions,
        scheduler,
        Random(1),
        inSync,
    )

    @Test
    fun aPhoneInSyncIsToldThatTheKeyStaysAndSyncKeepsRunning() {
        val syncing = modelInSync { true }

        assertTrue(syncing.keepsVaultKey())
        val text = PasswordChangeCopy.explanation(syncing.keepsVaultKey())
        assertTrue(text.contains("keeps its encryption key"))
        assertTrue(text.contains("Sync keeps running"))
        assertTrue(text.contains("old recovery kit stops working"))
        assertFalse(text.contains("new encryption key"))
        assertFalse(text.contains("pause"))
    }

    @Test
    fun aPhoneNotInSyncIsToldThatTheVaultGetsANewKey() {
        val text = PasswordChangeCopy.explanation(model.keepsVaultKey())

        assertTrue(text.contains("new encryption key"))
        assertFalse(text.contains("Sync"))
    }

    @Test
    fun aPhoneNotInSyncGetsNoSyncWarning() {
        assertFalse(modelInSync { false }.keepsVaultKey())
        assertFalse(model.keepsVaultKey())
    }

    @Test
    fun aSyncStatusThatCannotBeReadShowsNoWarningAndDoesNotCrash() {
        assertFalse(modelInSync { error("status unreadable") }.keepsVaultKey())
    }

    @Test
    fun aClosedModelShowsNoSyncWarning() {
        val syncing = modelInSync { true }
        syncing.release()

        assertFalse(syncing.keepsVaultKey())
    }
}
