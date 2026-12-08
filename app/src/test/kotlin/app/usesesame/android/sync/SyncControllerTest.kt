package app.usesesame.android.sync

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConnectionStatus
import uniffi.sesame_mobile.SyncFailure
import uniffi.sesame_mobile.SyncLocalStatus
import uniffi.sesame_mobile.SyncOutcome

class SyncControllerTest {
    private lateinit var engine: FakeVaultEngine
    private lateinit var sessions: SessionHolder
    private lateinit var gateway: FakeSyncGateway
    private lateinit var scheduler: ManualScheduler
    private lateinit var controller: SyncController

    @Before
    fun setUp() {
        engine = FakeVaultEngine()
        sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
        gateway = FakeSyncGateway()
        scheduler = ManualScheduler()
        controller = SyncController(
            gateway = gateway,
            sessions = sessions,
            scheduler = scheduler,
            authority = SyncAuthority { sessions.currentEpoch() },
            wallClock = { 1_793_880_000_000L },
        )
    }

    private fun unlock() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
    }

    private fun joined() {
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

    private fun load(): SyncOverview? {
        var result: SyncOverview? = null
        controller.load { result = it.getOrNull() }
        scheduler.settle()
        return result
    }

    @Test
    fun loadingReportsANotLinkedAccount() {
        val overview = load()
        assertEquals(false, overview?.configured)
        assertEquals(SyncBlocker.None, controller.blocker())
    }

    @Test
    fun aMissingIdentityIsAnExplicitBlocker() {
        gateway.local = SyncLocalStatus(enrolled = true, joined = true, identityPresent = false)
        val overview = load()
        assertFalse(overview!!.identityPresent)
        assertEquals(SyncBlocker.IdentityLost, controller.blocker())
    }

    @Test
    fun aLinkedPhoneWithoutAnIdentityIsNotLostYet() {
        gateway.local = SyncLocalStatus(enrolled = true, joined = false, identityPresent = false)
        load()
        assertEquals(SyncBlocker.None, controller.blocker())
    }

    @Test
    fun aJoinedAccountReportsItsServerAndRun() {
        joined()
        val overview = load()
        assertTrue(overview!!.configured)
        assertTrue(overview.joined)
        assertTrue(overview.official)
    }

    @Test
    fun joiningReturnsTheNewKitAndZeroesThePassword() {
        unlock()
        val password = "fictional-otter-meadow-42".toByteArray()
        var joined: Result<uniffi.sesame_mobile.SyncJoinStatus>? = null
        controller.join("ABCDEFGHJK", "Android phone", password) { joined = it }
        scheduler.settle()
        assertEquals("ABCDEFGHJK", gateway.lastJoinCode)
        assertTrue(joined!!.isSuccess)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun aFailedJoinStillZeroesThePassword() {
        unlock()
        gateway.joinFailure = SyncFailure.InvalidInput()
        val password = "fictional-otter-meadow-42".toByteArray()
        var joined: Result<uniffi.sesame_mobile.SyncJoinStatus>? = null
        controller.join("ABCDEFGHJK", "Android phone", password) { joined = it }
        scheduler.settle()
        assertTrue(joined!!.isFailure)
        assertEquals(SyncErrorKind.InvalidInput, joined.exceptionOrNull()?.toSyncErrorKind())
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun takingANewKeyZeroesThePassword() {
        unlock()
        val password = "fictional-otter-meadow-42".toByteArray()
        var taken: Result<uniffi.sesame_mobile.SyncTakeKeyResult>? = null
        controller.takeNewKey(password) { taken = it }
        scheduler.settle()
        assertTrue(taken!!.isSuccess)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun takingANewKeyZeroesThePasswordAfterACorrectableFailure() {
        unlock()
        gateway.takeKeyFailure = SyncFailure.InvalidInput()
        val password = "fictional-otter-meadow-42".toByteArray()
        var taken: Result<uniffi.sesame_mobile.SyncTakeKeyResult>? = null
        controller.takeNewKey(password) { taken = it }
        scheduler.settle()
        assertTrue(taken!!.isFailure)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun leavingZeroesThePassword() {
        unlock()
        val password = "fictional-otter-meadow-42".toByteArray()
        controller.leave(password) {}
        scheduler.settle()
        assertEquals(1, gateway.leaveCalls)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun aFinishedCheckBecomesTheLastRun() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.PUSHED, revision = 9UL, deviceCount = 3u)
        var summary: SyncRunSummary? = null
        controller.syncNow { summary = it.getOrNull() }
        scheduler.settle()
        assertEquals(9UL, summary?.revision)
        assertEquals(3, summary?.deviceCount)
        assertEquals(SyncOutcome.PUSHED, controller.lastRun()?.outcome)
    }

    @Test
    fun aConflictBlocksTheNextAutomaticCheck() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.CONFLICT)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
        assertEquals(SyncBlocker.Conflict, controller.blocker())

        controller.onUnlocked()
        controller.onVaultSaved()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun aNeededKeyBlocksTheNextAutomaticCheck() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.NEEDS_NEW_KEY)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(SyncBlocker.NeedsNewKey, controller.blocker())

        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun anotherVaultPausesAutomaticChecksUntilTheNextUnlock() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.OTHER_VAULT)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(SyncBlocker.OtherVault, controller.blocker())

        controller.onVaultSaved()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)

        gateway.runStatus = status(SyncOutcome.UP_TO_DATE)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
        assertEquals(SyncBlocker.None, controller.blocker())
    }

    @Test
    fun aVaultWithAnotherKeyPausesAutomaticChecksUntilTheNextUnlock() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.OTHER_KEY)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(SyncBlocker.OtherKey, controller.blocker())

        controller.onVaultSaved()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)

        gateway.runStatus = status(SyncOutcome.UP_TO_DATE)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
        assertEquals(SyncBlocker.None, controller.blocker())
    }

    @Test
    fun unusableKeysAndMissingHistoryStopAutomaticChecksEvenAfterAnUnlock() {
        for ((outcome, blocker) in listOf(
            SyncOutcome.KEYS_UNUSABLE to SyncBlocker.KeysUnusable,
            SyncOutcome.HISTORY_NOT_KEPT to SyncBlocker.HistoryNotKept,
        )) {
            setUp()
            unlock()
            joined()
            gateway.runStatus = status(outcome)
            controller.onUnlocked()
            scheduler.advance(2_000)
            scheduler.settle()
            assertEquals(blocker, controller.blocker())

            controller.onUnlocked()
            controller.onVaultSaved()
            scheduler.advance(2_000)
            scheduler.settle()
            assertEquals(outcome.name, 1, gateway.syncCalls)
            assertEquals(blocker, controller.blocker())
        }
    }

    @Test
    fun aRemovalBlocksTheNextAutomaticCheck() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.LEFT_OR_REMOVED)
        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(SyncBlocker.Removed, controller.blocker())

        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun aLostIdentityBlocksTheNextAutomaticCheck() {
        unlock()
        gateway.local = SyncLocalStatus(enrolled = true, joined = true, identityPresent = false)
        load()
        assertEquals(SyncBlocker.IdentityLost, controller.blocker())

        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(0, gateway.syncCalls)
    }

    @Test
    fun resolvingAConflictAllowsTheNextAutomaticCheck() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.CONFLICT)
        controller.syncNow {}
        scheduler.settle()
        assertEquals(SyncBlocker.Conflict, controller.blocker())

        controller.resolveConflict(SyncConflictChoice.THIS_DEVICE) {}
        scheduler.settle()
        assertEquals(SyncBlocker.None, controller.blocker())
        assertEquals(SyncConflictChoice.THIS_DEVICE, gateway.lastKeep)

        controller.onUnlocked()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
    }

    @Test
    fun aBusyServerIsCheckedAgainAfterTheWaitItAskedFor() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.TRY_LATER, retryAfterSecs = 42UL)
        var summary: SyncRunSummary? = null
        controller.syncNow { summary = it.getOrNull() }
        scheduler.settle()
        assertEquals(SyncOutcome.TRY_LATER, summary?.outcome)
        assertEquals(42UL, summary?.retryAfterSecs)
        assertEquals(SyncBlocker.None, controller.blocker())
        gateway.runStatus = status(SyncOutcome.PUSHED)

        scheduler.advance(41_999)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
        scheduler.advance(1)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
        assertEquals(SyncOutcome.PUSHED, controller.lastRun()?.outcome)
    }

    @Test
    fun waitingForTheNewKeyIsCheckedAgainOnItsOwnAndBlocksNothing() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.WAITING_FOR_NEW_KEY, retryAfterSecs = 300UL)
        controller.syncNow {}
        scheduler.settle()
        assertEquals(SyncBlocker.None, controller.blocker())
        gateway.runStatus = status(SyncOutcome.PULLED, revision = 3UL)

        scheduler.advance(299_999)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
        scheduler.advance(1)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
        assertEquals(SyncOutcome.PULLED, controller.lastRun()?.outcome)
    }

    @Test
    fun aBusyServerWithoutAWaitIsCheckedAgainAfterTheDefault() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.TRY_LATER)
        controller.syncNow {}
        scheduler.settle()
        gateway.runStatus = status(SyncOutcome.UP_TO_DATE)
        scheduler.advance(4_999)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
        scheduler.advance(1)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
    }

    @Test
    fun aBusyRetryIsDroppedWhenTheVaultLocks() {
        unlock()
        joined()
        gateway.runStatus = status(SyncOutcome.TRY_LATER, retryAfterSecs = 3UL)
        controller.syncNow {}
        scheduler.settle()
        sessions.lock()
        scheduler.advance(3_000)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun aTooLargeVaultOrAnEndedLinkDoesNotBlockTheNextSave() {
        unlock()
        joined()
        for (outcome in listOf(SyncOutcome.TOO_LARGE, SyncOutcome.LINK_ENDED)) {
            gateway.runStatus = status(outcome)
            controller.syncNow {}
            scheduler.settle()
            assertEquals(outcome, controller.lastRun()?.outcome)
            assertEquals(SyncBlocker.None, controller.blocker())
        }
        controller.onVaultSaved()
        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(3, gateway.syncCalls)
    }

    @Test
    fun unlockingWaitsTwoSecondsBeforeTheFirstCheck() {
        unlock()
        joined()
        controller.onUnlocked()
        scheduler.advance(1_999)
        scheduler.settle()
        assertEquals(0, gateway.syncCalls)

        scheduler.advance(1)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun anotherSaveResetsTheTwoSecondWait() {
        unlock()
        joined()
        controller.onUnlocked()
        scheduler.advance(1_000)
        controller.onVaultSaved()
        scheduler.advance(1_999)
        scheduler.settle()
        assertEquals(0, gateway.syncCalls)

        scheduler.advance(1)
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
    }

    @Test
    fun aSaveDuringACheckIsSentAfterTheCheckFinishes() {
        unlock()
        joined()
        gateway.syncGate = { controller.onVaultSaved() }
        controller.syncNow {}
        scheduler.settle()
        assertEquals(1, gateway.syncCalls)
        assertEquals(1, scheduler.pendingDelayed())

        scheduler.advance(2_000)
        scheduler.settle()
        assertEquals(2, gateway.syncCalls)
    }

    @Test
    fun aResultAfterLockIsRefused() {
        unlock()
        joined()
        gateway.syncGate = { sessions.lock() }
        var result: Result<SyncRunSummary>? = null
        controller.syncNow { result = it }
        scheduler.settle()
        assertTrue(result!!.isFailure)
        assertEquals(SyncErrorKind.Stale, result.exceptionOrNull()?.toSyncErrorKind())
        assertNull(controller.lastRun())
    }

    @Test
    fun aResultAfterAVaultChangeIsRefused() {
        unlock()
        joined()
        gateway.syncGate = { controller.onVaultSaved() }
        var result: Result<SyncRunSummary>? = null
        controller.syncNow { result = it }
        scheduler.settle()
        assertTrue(result!!.isFailure)
        assertEquals(SyncErrorKind.Stale, result.exceptionOrNull()?.toSyncErrorKind())
    }

    @Test
    fun linkingClearsAPendingIdentityBlocker() {
        gateway.local = SyncLocalStatus(enrolled = true, joined = true, identityPresent = false)
        load()
        assertEquals(SyncBlocker.IdentityLost, controller.blocker())

        var linked: Result<uniffi.sesame_mobile.SyncLinkStatus>? = null
        controller.linkOfficial("fictional-website-code", "Android phone") { linked = it }
        scheduler.settle()
        assertTrue(linked!!.isSuccess)
        assertEquals(SyncBlocker.None, controller.blocker())
    }

    @Test
    fun unlinkClearsTheRunAndTheDebounce() {
        unlock()
        joined()
        controller.onUnlocked()
        assertTrue(scheduler.pendingDelayed() > 0)

        controller.unlink {}
        scheduler.settle()
        assertEquals(1, gateway.unlinkCalls)
        assertEquals(SyncBlocker.None, controller.blocker())
        assertNull(controller.lastRun())
        assertEquals(0, scheduler.pendingDelayed())
    }

}
