package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.sync.FINGERPRINT
import app.usesesame.android.sync.FakeSyncGateway
import app.usesesame.android.sync.SyncAuthority
import app.usesesame.android.sync.SyncController
import app.usesesame.android.sync.status
import app.usesesame.android.vault.FakeVaultEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConnectionStatus
import uniffi.sesame_mobile.SyncFailure
import uniffi.sesame_mobile.SyncLocalStatus
import uniffi.sesame_mobile.SyncOutcome

class SyncViewModelTest {
    private lateinit var engine: FakeVaultEngine
    private lateinit var sessions: SessionHolder
    private lateinit var gateway: FakeSyncGateway
    private lateinit var controller: SyncController
    private lateinit var controllerScheduler: ManualScheduler
    private lateinit var uiScheduler: ManualScheduler
    private lateinit var model: SyncViewModel

    @Before
    fun setUp() {
        engine = FakeVaultEngine()
        sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
        gateway = FakeSyncGateway()
        controllerScheduler = ManualScheduler()
        controller = SyncController(
            gateway = gateway,
            sessions = sessions,
            controllerScheduler,
            SyncAuthority { sessions.currentEpoch() },
            wallClock = { 1_793_880_000_000L },
        )
        uiScheduler = ManualScheduler()
        model = SyncViewModel(controller, sessions, uiScheduler)
    }

    private fun unlock() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
    }

    private fun joinedLocal() {
        gateway.local = SyncLocalStatus(enrolled = true, joined = true, identityPresent = true)
        gateway.connection = SyncConnectionStatus(
            connected = true,
            state = "connected",
            deviceName = "Android phone",
            expiresAt = null,
            serverAddress = null,
            serverName = null,
            serverFingerprint = null,
            syncAvailable = true,
        )
    }

    private fun linkedNotJoinedLocal() {
        gateway.local = SyncLocalStatus(enrolled = true, joined = false, identityPresent = false)
        gateway.connection = SyncConnectionStatus(
            connected = true,
            state = "connected",
            deviceName = "Android phone",
            expiresAt = null,
            serverAddress = null,
            serverName = null,
            serverFingerprint = null,
            syncAvailable = true,
        )
    }

    private fun open() {
        model.open()
        controllerScheduler.settle()
    }

    private fun settle() {
        controllerScheduler.settle()
        uiScheduler.settle()
    }

    private fun openedJoined() {
        unlock()
        joinedLocal()
        open()
        assertTrue(model.stage is SyncStage.Joined)
    }

    @Test
    fun noAccountOpensTheServerChoice() {
        open()
        assertTrue(model.stage is SyncStage.NotLinked)
        assertEquals(SyncCopy.SUMMARY_NOT_LINKED, model.summary)
    }

    @Test
    fun aLinkedAccountOpensThePairingForm() {
        linkedNotJoinedLocal()
        open()
        assertTrue(model.stage is SyncStage.LinkedNotJoined)
        assertEquals(SyncCopy.SUMMARY_LINKED, model.summary)
    }

    @Test
    fun linkingTheSesameAccountMovesToThePairingForm() {
        gateway.local = SyncLocalStatus(enrolled = false, joined = false, identityPresent = false)
        open()
        gateway.local = SyncLocalStatus(enrolled = true, joined = false, identityPresent = true)
        val code = "fictional-website-code".toByteArray()
        model.linkOfficial(code)
        settle()
        assertTrue(model.stage is SyncStage.LinkedNotJoined)
        assertTrue(code.all { it == 0.toByte() })
    }

    @Test
    fun aSelfHostedServerShowsItsNameAndFingerprintBeforeLinking() {
        open()
        model.selectServer(SyncServerChoice.SelfHosted)
        model.inspectServer("https://sync.example.test")
        settle()
        val stage = model.stage as SyncStage.NotLinked
        assertEquals("Example Sync", stage.inspection?.name)
        assertEquals(SyncCopy.groupFingerprint(FINGERPRINT), SyncCopy.groupFingerprint(stage.inspection!!.fingerprint))
    }

    @Test
    fun aSelfHostedLinkUsesTheAddressThatWasChecked() {
        open()
        model.selectServer(SyncServerChoice.SelfHosted)
        model.inspectServer("https://sync.example.test")
        settle()
        gateway.local = SyncLocalStatus(enrolled = true, joined = false, identityPresent = false)
        model.linkCustomServer("fictional-website-code".toByteArray())
        settle()
        assertEquals("https://sync.example.test", gateway.lastCustomInput)
        assertTrue(model.stage is SyncStage.LinkedNotJoined)
    }

    @Test
    fun aLostIdentityOnOpenShowsTheResetScreen() {
        unlock()
        gateway.local = SyncLocalStatus(enrolled = true, joined = true, identityPresent = false)
        open()
        assertEquals(SyncProblemKind.IdentityLost, (model.stage as SyncStage.Problem).kind)
        assertEquals(SyncCopy.SUMMARY_ATTENTION, model.summary)
    }

    @Test
    fun aSelfHostedLinkKeepsACodeThatCameWithTheAddress() {
        open()
        model.selectServer(SyncServerChoice.SelfHosted)
        model.inspectServer("https://sync.example.test/link#code=fictional-code")
        settle()
        gateway.local = SyncLocalStatus(enrolled = true, joined = false, identityPresent = false)
        model.linkCustomServer(ByteArray(0))
        settle()
        assertEquals("https://sync.example.test/link#code=fictional-code", gateway.lastCustomInput)
    }

    @Test
    fun joiningShowsTheNewKitThenTheJoinedScreen() {
        unlock()
        linkedNotJoinedLocal()
        open()
        val code = "ABCDEFGHJK".toByteArray()
        val password = "fictional-otter-meadow-42".toByteArray()
        model.join(code, password)
        settle()
        val kit = model.stage as SyncStage.ShowKit
        assertEquals(SyncKitKind.Joined, kit.kind)
        assertArrayEquals("ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray(), kit.kit)
        assertTrue(code.all { it == 0.toByte() })
        assertTrue(password.all { it == 0.toByte() })

        joinedLocal()
        model.continueAfterKit()
        settle()
        assertTrue(model.stage is SyncStage.Joined)
    }

    @Test
    fun joiningWithAKeptKitSkipsTheKitScreenAndForgetsTheKit() {
        unlock()
        linkedNotJoinedLocal()
        open()
        val kept = "ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray()
        model.keepRecoveryKit(kept)
        joinedLocal()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        settle()
        assertArrayEquals("ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray(), gateway.lastKeptKit)
        assertTrue(kept.all { it == 0.toByte() })
        val joined = model.stage as SyncStage.Joined
        assertEquals(SyncCopy.JOINED_NOTICE, joined.notice)
    }

    @Test
    fun lockingForgetsAKeptKitSoTheJoinMakesANewOne() {
        unlock()
        linkedNotJoinedLocal()
        open()
        val kept = "ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray()
        model.keepRecoveryKit(kept)
        sessions.lock()
        settle()
        assertTrue(kept.all { it == 0.toByte() })
        unlock()
        open()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        settle()
        assertEquals(null, gateway.lastKeptKit)
        assertTrue(model.stage is SyncStage.ShowKit)
    }

    @Test
    fun reopeningTheScreenKeepsAnUnsavedKit() {
        unlock()
        linkedNotJoinedLocal()
        open()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        settle()
        val before = model.stage as SyncStage.ShowKit

        model.open()
        settle()
        val after = model.stage as SyncStage.ShowKit
        assertArrayEquals(before.kit, after.kit)
    }

    @Test
    fun aJoinFailureStaysOnThePairingForm() {
        unlock()
        linkedNotJoinedLocal()
        open()
        gateway.joinFailure = uniffi.sesame_mobile.SyncFailure.InvalidInput()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        settle()
        val stage = model.stage as SyncStage.LinkedNotJoined
        assertFalse(stage.waiting)
        assertEquals(SyncCopy.JOIN_CODE_WRONG, stage.error)
    }

    @Test
    fun aJoinOvertakenByAKeyChangeOffersToStopItWithTheMasterPassword() {
        unlock()
        linkedNotJoinedLocal()
        open()
        gateway.joinFailure = uniffi.sesame_mobile.SyncFailure.JoinOvertaken()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        settle()
        val problem = model.stage as SyncStage.Problem
        assertEquals(SyncProblemKind.JoinOvertaken, problem.kind)
        assertEquals(SyncCopy.STOP_JOINING, SyncCopy.problemAction(problem.kind))

        model.requestStopJoining()
        assertEquals(SyncStage.Leave(stopJoining = true), model.stage)
        model.leave("fictional-otter-meadow-42".toByteArray())
        settle()

        assertEquals(1, gateway.leaveCalls)
        assertTrue(model.stage is SyncStage.LinkedNotJoined)
    }

    @Test
    fun stoppingAJoinIsOfferedOnlyForAnOvertakenJoin() {
        openedJoined()
        model.requestStopJoining()
        assertTrue(model.stage is SyncStage.Joined)
    }

    @Test
    fun cancellingAJoinReturnsToThePairingForm() {
        unlock()
        linkedNotJoinedLocal()
        open()
        model.join("ABCDEFGHJK".toByteArray(), "fictional-otter-meadow-42".toByteArray())
        assertTrue((model.stage as SyncStage.LinkedNotJoined).waiting)
        model.cancelJoin()
        settle()
        assertEquals(1, gateway.cancelJoinCalls)
        assertFalse((model.stage as SyncStage.LinkedNotJoined).waiting)
    }

    @Test
    fun aConflictShowsBothSidesAndKeepsTheChosenCopy() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.CONFLICT)
        model.syncNow()
        settle()
        val conflict = model.stage as SyncStage.Conflict
        assertEquals("This device", conflict.details?.thisDevice?.deviceLabel)
        assertEquals("Work desktop", conflict.details?.otherDevice?.deviceLabel)

        model.resolveConflict(SyncConflictChoice.OTHER_DEVICE)
        settle()
        assertEquals(SyncConflictChoice.OTHER_DEVICE, gateway.lastKeep)
        val joined = model.stage as SyncStage.Joined
        assertEquals(SyncCopy.KEPT_OTHER_DEVICE, joined.notice)
    }

    @Test
    fun aNeededKeyAsksForThePasswordAndShowsTheReplacementKit() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.NEEDS_NEW_KEY)
        model.syncNow()
        settle()
        assertTrue(model.stage is SyncStage.NeedsNewKey)

        val password = "fictional-otter-meadow-42".toByteArray()
        model.takeNewKey(password)
        settle()
        val kit = model.stage as SyncStage.ShowKit
        assertEquals(SyncKitKind.NewKey, kit.kind)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kit.kit, Charsets.UTF_8))
        assertTrue(password.all { it == 0.toByte() })
    }

    private fun interruptedKit() = uniffi.sesame_mobile.SyncTakeKeyResult(
        recoveryKit = "HJKLM-NPQRS-TUVWX-YZ234-56789",
        vaultEpoch = 4UL,
    )

    @Test
    fun aKitLeftBehindByAnInterruptedChangeIsShownWhenSyncIsOpened() {
        unlock()
        joinedLocal()
        gateway.pendingKit = interruptedKit()

        open()

        val kit = model.stage as SyncStage.ShowKit
        assertEquals(SyncKitKind.Pending, kit.kind)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kit.kit, Charsets.UTF_8))
        assertEquals(0, gateway.acknowledgeCalls)
    }

    @Test
    fun lockingWhileTheKitIsShownBringsTheKitBackAfterTheNextUnlock() {
        unlock()
        joinedLocal()
        gateway.pendingKit = interruptedKit()
        open()
        val shown = model.stage as SyncStage.ShowKit

        sessions.lock()
        settle()

        assertTrue(model.stage is SyncStage.Loading)
        assertTrue(shown.kit.all { it == 0.toByte() })
        assertEquals(0, gateway.acknowledgeCalls)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", gateway.pendingKit?.recoveryKit)

        unlock()
        open()

        val again = model.stage as SyncStage.ShowKit
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(again.kit, Charsets.UTF_8))
    }

    @Test
    fun theKitIsAcknowledgedOnlyWhenThePersonContinues() {
        unlock()
        joinedLocal()
        gateway.pendingKit = interruptedKit()
        open()
        val shown = model.stage as SyncStage.ShowKit
        assertEquals(0, gateway.acknowledgeCalls)

        model.continueAfterKit()
        settle()

        assertEquals(1, gateway.acknowledgeCalls)
        assertTrue(shown.kit.all { it == 0.toByte() })
        val joined = model.stage as SyncStage.Joined
        assertEquals(SyncCopy.NEW_KEY_NOTICE, joined.notice)
    }

    @Test
    fun aKitThatCouldNotBeAcknowledgedStaysOnScreenAndCanBeTriedAgain() {
        unlock()
        joinedLocal()
        gateway.pendingKit = interruptedKit()
        open()
        gateway.acknowledgeFailure = uniffi.sesame_mobile.SyncFailure.StorageFailed()

        model.continueAfterKit()
        settle()

        val kept = model.stage as SyncStage.ShowKit
        assertEquals(SyncCopy.KIT_NOT_CONFIRMED, kept.error)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kept.kit, Charsets.UTF_8))

        gateway.acknowledgeFailure = null
        model.continueAfterKit()
        settle()

        assertEquals(2, gateway.acknowledgeCalls)
        assertTrue(model.stage is SyncStage.Joined)
    }

    @Test
    fun theNewKeyKitIsAcknowledgedBeforeTheJoinedScreenReturns() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.NEEDS_NEW_KEY)
        model.syncNow()
        settle()
        model.takeNewKey("fictional-otter-meadow-42".toByteArray())
        settle()
        assertEquals(0, gateway.acknowledgeCalls)
        gateway.pendingKit = interruptedKit()

        model.continueAfterKit()
        settle()

        assertEquals(1, gateway.acknowledgeCalls)
        assertNull(gateway.pendingKit)
    }

    @Test
    fun aResetRefusedForAnUnseenKitShowsTheKitInsteadOfAPasswordForm() {
        openedJoined()
        gateway.pendingKit = interruptedKit()
        model.requestUnlink()
        gateway.failure = uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()

        model.unlink()
        settle()

        val kit = model.stage as SyncStage.ShowKit
        assertEquals(SyncKitKind.Pending, kit.kind)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kit.kit, Charsets.UTF_8))
    }

    @Test
    fun aWrongKeyPasswordStaysOnThePasswordForm() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.NEEDS_NEW_KEY)
        model.syncNow()
        settle()
        gateway.takeKeyFailure = uniffi.sesame_mobile.SyncFailure.InvalidInput()
        model.takeNewKey("fictional".toByteArray())
        settle()
        val stage = model.stage as SyncStage.NeedsNewKey
        assertEquals(SyncCopy.PASSWORD_WRONG, stage.passwordError)
    }

    @Test
    fun aNewKeyRefusedForAnUnseenKitShowsTheKitInsteadOfThePasswordForm() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.NEEDS_NEW_KEY)
        model.syncNow()
        settle()
        gateway.pendingKit = interruptedKit()
        gateway.takeKeyFailure = uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()
        model.takeNewKey("fictional-otter-meadow-42".toByteArray())
        settle()
        val kit = model.stage as SyncStage.ShowKit
        assertEquals(SyncKitKind.Pending, kit.kind)
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kit.kit, Charsets.UTF_8))
    }

    @Test
    fun eachProblemOutcomeShowsTheMatchingScreen() {
        val expected = mapOf(
            SyncOutcome.IDENTITY_LOST to SyncProblemKind.IdentityLost,
            SyncOutcome.LEFT_OR_REMOVED to SyncProblemKind.Removed,
            SyncOutcome.INCOMPATIBLE_VERSION to SyncProblemKind.Incompatible,
            SyncOutcome.OFFLINE to SyncProblemKind.Offline,
            SyncOutcome.SERVER_REFUSED to SyncProblemKind.ServerRefused,
            SyncOutcome.FORK_ALARM to SyncProblemKind.Fork,
            SyncOutcome.TRY_LATER to SyncProblemKind.TryLater,
            SyncOutcome.TOO_LARGE to SyncProblemKind.TooLarge,
            SyncOutcome.LINK_ENDED to SyncProblemKind.LinkEnded,
            SyncOutcome.OTHER_VAULT to SyncProblemKind.OtherVault,
            SyncOutcome.OTHER_KEY to SyncProblemKind.OtherKey,
            SyncOutcome.KEYS_UNUSABLE to SyncProblemKind.KeysUnusable,
            SyncOutcome.HISTORY_NOT_KEPT to SyncProblemKind.HistoryNotKept,
            SyncOutcome.WAITING_FOR_NEW_KEY to SyncProblemKind.WaitingForNewKey,
        )
        expected.forEach { (outcome, kind) ->
            setUp()
            openedJoined()
            gateway.runStatus = status(outcome)
            model.syncNow()
            settle()
            assertEquals(outcome.name, kind, (model.stage as SyncStage.Problem).kind)
            model.release()
        }
    }

    @Test
    fun waitingForTheNewKeySaysWhenSesameChecksAgain() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.WAITING_FOR_NEW_KEY, retryAfterSecs = 300UL)
        model.syncNow()
        settle()
        val stage = model.stage as SyncStage.Problem
        assertEquals(SyncProblemKind.WaitingForNewKey, stage.kind)
        assertEquals("Sesame will check again in 5 minutes.", stage.detail)
        assertEquals(SyncCopy.WAITING_FOR_NEW_KEY_TITLE, SyncCopy.problemTitle(stage.kind))
        assertEquals(SyncCopy.TRY_AGAIN, SyncCopy.problemAction(stage.kind))
    }

    @Test
    fun aBusyServerSaysWhenSesameChecksAgain() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.TRY_LATER, retryAfterSecs = 42UL)
        model.syncNow()
        settle()
        val stage = model.stage as SyncStage.Problem
        assertEquals(SyncProblemKind.TryLater, stage.kind)
        assertEquals("Sesame will check again in 42 seconds.", stage.detail)
    }

    @Test
    fun theNewSyncFailuresShowTheirOwnScreens() {
        val expected = mapOf(
            SyncFailure.TryLater() to SyncProblemKind.TryLater,
            SyncFailure.TooLarge() to SyncProblemKind.TooLarge,
            SyncFailure.LinkEnded() to SyncProblemKind.LinkEnded,
            SyncFailure.KeysUnusable() to SyncProblemKind.KeysUnusable,
            SyncFailure.HistoryNotKept() to SyncProblemKind.HistoryNotKept,
        )
        expected.forEach { (failure, kind) ->
            setUp()
            openedJoined()
            gateway.failure = failure
            model.syncNow()
            settle()
            assertEquals(failure.toString(), kind, (model.stage as SyncStage.Problem).kind)
            model.release()
        }
    }

    @Test
    fun conflictBackupsCanBeListedAndRestoredWithAConfirmation() {
        openedJoined()
        model.openBackups()
        settle()
        val backups = model.stage as SyncStage.Backups
        assertEquals(1, backups.backups?.size)

        model.requestRestore(backups.backups!!.first())
        assertTrue((model.stage as SyncStage.Backups).confirming != null)
        model.confirmRestore()
        settle()
        assertEquals("this-device.sesame", gateway.lastRestoredName)
        val joined = model.stage as SyncStage.Joined
        assertEquals(SyncCopy.RESTORED, joined.notice)
    }

    @Test
    fun aPhoneWithItemsIsToldTheJoinReplacesThemAndWhereTheCopyGoes() {
        unlock()
        linkedNotJoinedLocal()
        open()
        val stage = model.stage as SyncStage.LinkedNotJoined
        assertEquals(4, stage.overview.phoneItemCount)
        assertEquals(SyncCopy.joinWarning(4), stage.replaceWarning)
        assertTrue(stage.replaceWarning!!.contains("4 items"))
    }

    @Test
    fun aPhoneWithAnEmptyVaultIsNotWarnedBeforeJoining() {
        unlock()
        val session = engine.sessions.last()
        session.backupStatusValue = session.backupStatusValue.copy(itemCount = 0)
        linkedNotJoinedLocal()
        open()
        val stage = model.stage as SyncStage.LinkedNotJoined
        assertEquals(0, stage.overview.phoneItemCount)
        assertNull(stage.replaceWarning)
    }

    @Test
    fun aPhoneWhoseItemsCannotBeCountedIsStillWarned() {
        linkedNotJoinedLocal()
        open()
        val stage = model.stage as SyncStage.LinkedNotJoined
        assertNull(stage.overview.phoneItemCount)
        assertEquals(SyncCopy.JOIN_REPLACES_UNKNOWN, stage.replaceWarning)
    }

    @Test
    fun aCopyThisVaultKeyCannotOpenIsListedButNotOfferedForRestore() {
        val unopenable = SyncConflictBackup("old.sesame", "this-device", 4UL, 0UL, "1793870000", false)
        gateway.backups = gateway.backups + unopenable
        openedJoined()
        model.openBackups()
        settle()
        val backups = model.stage as SyncStage.Backups
        assertEquals(2, backups.backups?.size)
        model.requestRestore(unopenable)
        assertNull((model.stage as SyncStage.Backups).confirming)
    }

    @Test
    fun retryingAProblemRunsAnotherCheck() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.OFFLINE)
        model.syncNow()
        settle()
        assertTrue(model.stage is SyncStage.Problem)

        gateway.runStatus = status(SyncOutcome.UP_TO_DATE)
        model.retry()
        settle()
        assertEquals(2, gateway.syncCalls)
        assertTrue(model.stage is SyncStage.Joined)
    }

    @Test
    fun leavingNeedsThePasswordAndReturnsToTheLinkedScreen() {
        openedJoined()
        model.requestLeave()
        assertTrue(model.stage is SyncStage.Leave)
        linkedNotJoinedLocal()
        model.leave("fictional-otter-meadow-42".toByteArray())
        settle()
        assertTrue(model.stage is SyncStage.LinkedNotJoined)
        assertEquals(1, gateway.leaveCalls)
    }

    @Test
    fun unlinkingConfirmsAndReturnsToTheServerChoice() {
        openedJoined()
        model.requestUnlink()
        assertTrue(model.stage is SyncStage.Unlink)
        gateway.local = SyncLocalStatus(enrolled = false, joined = false, identityPresent = false)
        model.unlink()
        settle()
        assertTrue(model.stage is SyncStage.NotLinked)
        assertEquals(1, gateway.unlinkCalls)
    }

    @Test
    fun resettingSyncWithAnUnshownKitLeadsToFinishingTheKeyChange() {
        openedJoined()
        model.requestUnlink()
        gateway.failure = uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()
        model.unlink()
        settle()
        val stage = model.stage as SyncStage.NeedsNewKey
        assertTrue(stage.unfinished)
        assertEquals(1, gateway.unlinkCalls)

        gateway.failure = null
        val password = "fictional-otter-meadow-42".toByteArray()
        model.takeNewKey(password)
        settle()
        val kit = model.stage as SyncStage.ShowKit
        assertEquals("HJKLM-NPQRS-TUVWX-YZ234-56789", String(kit.kit, Charsets.UTF_8))
    }

    @Test
    fun leavingSyncWithAnUnshownKitLeadsToFinishingTheKeyChange() {
        openedJoined()
        model.requestLeave()
        gateway.leaveFailure = uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()
        model.leave("fictional-otter-meadow-42".toByteArray())
        settle()
        val stage = model.stage as SyncStage.NeedsNewKey
        assertTrue(stage.unfinished)
        assertEquals(1, gateway.leaveCalls)
    }

    @Test
    fun anUnfinishedKeyChangeIsOfferedAgainWhenSyncIsOpenedLater() {
        openedJoined()
        model.requestUnlink()
        gateway.failure = uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()
        model.unlink()
        settle()
        model.leave()
        gateway.failure = null
        open()
        assertTrue(model.stage is SyncStage.NeedsNewKey)
    }

    @Test
    fun aDroppedLoadIsRestartedWhenSettingsIsShown() {
        unlock()
        joinedLocal()
        model.open()
        assertTrue(model.stage is SyncStage.Loading)
        assertNull(model.summary)

        sessions.lock()
        assertTrue(model.stage is SyncStage.Loading)
        assertNull(model.summary)
        settle()
        assertNull(model.summary)

        unlock()
        joinedLocal()
        model.open()
        settle()
        assertEquals(SyncCopy.SUMMARY_JOINED, model.summary)
    }

    @Test
    fun lockingClearsTheScreenAndRefusesALateResult() {
        openedJoined()
        gateway.syncGate = { sessions.lock() }
        model.syncNow()
        controllerScheduler.runBackground()
        assertEquals(SyncStage.Loading, model.stage)
        settle()
        assertEquals(SyncStage.Loading, model.stage)
    }

    @Test
    fun theSettingsSummaryNeverClaimsTheVaultIsUpToDate() {
        openedJoined()
        assertEquals(SyncCopy.SUMMARY_JOINED, model.summary)
        assertFalse(model.summary.orEmpty().contains("Synced", ignoreCase = true))
        assertFalse(model.summary.orEmpty().contains("Up to date", ignoreCase = true))
    }

    @Test
    fun aFreshSyncCheckUpdatesTheJoinedDetails() {
        openedJoined()
        gateway.runStatus = status(SyncOutcome.PULLED, revision = 12UL, deviceCount = 4u)
        model.syncNow()
        settle()
        val stage = model.stage as SyncStage.Joined
        assertEquals(12UL, stage.run?.revision)
        assertEquals(4, stage.run?.deviceCount)
    }
}
