package app.usesesame.android.session

import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ItemDraft
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionHolderTest {
    private class FakeScheduler : IdleScheduler {
        var action: (() -> Unit)? = null
        var delay: Long? = null
        var cancels = 0

        override fun postDelayed(delayMs: Long, action: () -> Unit) {
            this.action = action
            delay = delayMs
        }

        override fun cancel() {
            cancels += 1
            action = null
            delay = null
        }
    }

    private val engine = FakeVaultEngine()
    private val scheduler = FakeScheduler()
    private var now = 1_000L
    private val holder = SessionHolder(engine, { now }, scheduler)

    private fun unlock() = holder.unlock("/vault/vault.sesame", "correct horse".toByteArray())

    private fun assertLocked(block: () -> Unit) {
        try {
            block()
            fail("expected the vault to be locked")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.Locked, error.kind)
        }
    }

    @Test
    fun recoveryUnlockWipesKitAndRejectsStaleSession() {
        val kit = app.usesesame.android.vault.SETUP_KIT.toByteArray()
        engine.onUnlock = { holder.lock() }
        assertLocked { holder.unlockRecovery("/v", kit) }
        assertArrayEquals(ByteArray(kit.size), kit)
        assertFalse(holder.isUnlocked())
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun recoveryUnlockInstallsSessionWithoutPresence() {
        val kit = app.usesesame.android.vault.SETUP_KIT.toByteArray()
        holder.unlockRecovery("/v", kit)
        assertArrayEquals(ByteArray(kit.size), kit)
        assertTrue(holder.isUnlocked())
        assertFalse(engine.sessions.single().presenceGranted)
    }

    @Test
    fun recoveryUnlockTokenRejectsLockAndReplacementSession() {
        val token = holder.unlockRecovery("/v", app.usesesame.android.vault.SETUP_KIT.toByteArray())
        var called = false
        holder.withSessionAtEpoch(token) { called = true }
        assertTrue(called)
        holder.lock()
        unlock()
        assertLocked { holder.withSessionAtEpoch(token) { fail("stale callback ran") } }
    }

    @Test
    fun recoveryUnlockTokenRejectsSessionReplacedWithoutLock() {
        val token = holder.unlockRecovery("/v", app.usesesame.android.vault.SETUP_KIT.toByteArray())
        unlock()
        assertLocked { holder.withSessionAtEpoch(token) { fail("stale callback ran") } }
    }

    @Test
    fun recoveryUnlockWipesWrongKit() {
        val kit = "fictional-wrong-kit".toByteArray()
        try {
            holder.unlockRecovery("/v", kit)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.WrongRecoveryKit, error.kind)
        }
        assertArrayEquals(ByteArray(kit.size), kit)
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun startsLocked() {
        assertFalse(holder.isUnlocked())
        assertLocked { holder.withSession { it.logins() } }
    }

    @Test
    fun shorteningTheIdleDelayLocksAnAlreadyExpiredSession() {
        unlock()
        now += 60_000
        holder.setIdleTimeoutMs(60_000)
        assertFalse(holder.isUnlocked())
        assertTrue(engine.sessions.single().locked)
    }

    @Test
    fun changingTheIdleDelayPreservesElapsedIdleTime() {
        unlock()
        now += 30_000
        holder.setIdleTimeoutMs(60_000)
        assertEquals(30_000L, scheduler.delay)
        now += 30_000
        scheduler.action!!.invoke()
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun realInteractionExtendsTheIdleDeadlineWithoutReopeningAnExpiredSession() {
        unlock()
        now += IDLE_TIMEOUT_MS - 1
        holder.onUserInteraction()
        now += 2
        assertTrue(holder.isUnlocked())
        now += IDLE_TIMEOUT_MS
        holder.onUserInteraction()
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun unlockOpensOneSessionAndSchedulesTheIdleCheck() {
        unlock()
        assertTrue(holder.isUnlocked())
        assertEquals(IDLE_TIMEOUT_MS, scheduler.delay)
        assertEquals(2, holder.withSession { it.logins() }.size)
    }

    @Test
    fun unlockWipesThePasswordOnSuccess() {
        val password = "correct horse".toByteArray()
        holder.unlock("/v", password)
        assertArrayEquals(ByteArray(password.size), password)
    }

    @Test
    fun failedUnlockWipesThePasswordAndStaysLocked() {
        val password = "wrong".toByteArray()
        try {
            holder.unlock("/v", password)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.UnlockFailed, error.kind)
        }
        assertArrayEquals(ByteArray(password.size), password)
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun explicitLockLocksAndClosesTheSession() {
        unlock()
        val session = engine.sessions.single()
        holder.lock()
        assertTrue(session.locked)
        assertTrue(session.closed)
        assertFalse(holder.isUnlocked())
        assertNull(scheduler.action)
    }

    @Test
    fun withEpochRunsForANoSessionOperationAndRejectsALaterLock() {
        var called = false
        holder.withEpoch(holder.currentEpoch()) { called = true }
        assertTrue(called)
        val epoch = holder.currentEpoch()
        holder.lock()
        assertLocked { holder.withEpoch(epoch) { fail("stale callback ran") } }
    }

    @Test
    fun withEpochHoldsTheSessionMonitorAgainstLock() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val operation = thread {
            holder.withEpoch(holder.currentEpoch()) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            finished.countDown()
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val locking = thread { holder.lock() }
        try {
            assertFalse(finished.await(300, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            operation.join(5_000)
            locking.join(5_000)
        }
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        assertEquals(1L, holder.currentEpoch())
    }

    @Test
    fun lockNotifiesListenersOnceAndOnlyWhenUnlocked() {
        var notified = 0
        holder.addLockListener { notified += 1 }
        holder.lock()
        assertEquals(0, notified)
        unlock()
        holder.lock()
        holder.lock()
        assertEquals(1, notified)
    }

    @Test
    fun lockListenersFinishBeforeAnotherSessionIsInstalled() {
        unlock()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val attempted = CountDownLatch(1)
        val installed = CountDownLatch(1)
        holder.addLockListener {
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
        }
        val locking = thread { holder.lock() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val unlocking = thread {
            attempted.countDown()
            unlock()
            installed.countDown()
        }
        try {
            assertTrue(attempted.await(5, TimeUnit.SECONDS))
            assertFalse(installed.await(300, TimeUnit.MILLISECONDS))
        } finally {
            release.countDown()
            locking.join(5_000)
            unlocking.join(5_000)
        }
        assertTrue(installed.await(5, TimeUnit.SECONDS))
        assertTrue(holder.isUnlocked())
    }

    @Test
    fun everyExpiryPathNotifiesOnce() {
        val expire: List<(SessionHolder, FakeScheduler) -> Unit> = listOf(
            { session, _ -> session.isUnlocked() },
            { session, _ -> assertLocked { session.withSession { it.vaultName() } } },
            { session, _ -> session.onUserInteraction() },
            { session, _ -> session.setIdleTimeoutMs(60_000) },
            { _, idle -> idle.action!!.invoke() },
        )
        expire.forEach { trigger ->
            var time = 0L
            val idle = FakeScheduler()
            val session = SessionHolder(FakeVaultEngine(), { time }, idle, 60_000)
            var calls = 0
            session.addLockListener { calls++ }
            session.unlock("/v", "correct horse".toByteArray())
            time = 60_000
            trigger(session, idle)
            session.lock()
            assertEquals(1, calls)
            assertFalse(session.isUnlocked())
        }
    }

    @Test
    fun aFailingLockListenerDoesNotPreventOtherListenersOrCleanup() {
        unlock()
        var called = false
        holder.addLockListener { throw IllegalStateException() }
        holder.addLockListener { called = true; assertFalse(holder.isUnlocked()) }
        holder.lock()
        assertTrue(called)
        assertTrue(engine.sessions.single().closed)
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun reentrantUnlockCannotInstallDuringLockNotification() {
        unlock()
        var refused = false
        holder.addLockListener {
            try { unlock() } catch (error: VaultException) { refused = error.kind == VaultErrorKind.Locked }
        }
        holder.lock()
        assertTrue(refused)
        assertFalse(holder.isUnlocked())
        assertTrue(engine.sessions.all { it.closed })
    }

    @Test
    fun removedListenerIsNotNotified() {
        var notified = 0
        val remove = holder.addLockListener { notified += 1 }
        remove()
        unlock()
        holder.lock()
        assertEquals(0, notified)
    }

    @Test
    fun accessAfterFiveIdleMinutesLocksTheVault() {
        unlock()
        now += IDLE_TIMEOUT_MS
        assertLocked { holder.withSession { it.logins() } }
        assertTrue(engine.sessions.single().locked)
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun accessJustBeforeTheLimitKeepsTheVaultOpen() {
        unlock()
        now += IDLE_TIMEOUT_MS - 1
        assertEquals(2, holder.withSession { it.logins() }.size)
    }

    @Test
    fun eachUseRestartsTheIdleClock() {
        unlock()
        now += IDLE_TIMEOUT_MS - 1_000
        holder.withSession { it.logins() }
        now += IDLE_TIMEOUT_MS - 1_000
        assertTrue(holder.isUnlocked())
    }

    @Test
    fun scheduledCheckLocksAnIdleVaultAndNotifies() {
        var notified = 0
        holder.addLockListener { notified += 1 }
        unlock()
        now += IDLE_TIMEOUT_MS
        scheduler.action!!.invoke()
        assertEquals(1, notified)
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun scheduledCheckKeepsAnActiveVault() {
        unlock()
        val check = scheduler.action!!
        now += IDLE_TIMEOUT_MS - 1
        check()
        assertTrue(holder.isUnlocked())
    }

    @Test
    fun lockDuringUnlockDiscardsTheNewSession() {
        engine.onUnlock = { holder.lock() }
        assertLocked { unlock() }
        assertFalse(holder.isUnlocked())
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun unlockingAgainClosesThePreviousSession() {
        unlock()
        unlock()
        assertEquals(2, engine.sessions.size)
        assertTrue(engine.sessions[0].closed)
        assertFalse(engine.sessions[1].closed)
        assertNotNull(holder.withSession { it.vaultName() })
    }

    @Test
    fun failureInsideTheSessionBlockKeepsTheVaultOpen() {
        unlock()
        try {
            holder.withSession { it.beginRelease("missing", app.usesesame.android.vault.FillTarget("a.b", listOf("x"))) }
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ItemNotFound, error.kind)
        }
        assertTrue(holder.isUnlocked())
    }

    @Test
    fun aQuietUseDoesNotRestartTheIdleClock() {
        unlock()
        now += IDLE_TIMEOUT_MS - 1_000
        holder.withSession(touch = false) { it.logins() }
        now += 1_000
        assertFalse(holder.isUnlocked())
    }

    @Test
    fun aQuietUseOfAnIdleVaultStillLocksIt() {
        unlock()
        now += IDLE_TIMEOUT_MS
        assertLocked { holder.withSession(touch = false) { it.logins() } }
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun adoptingASessionStartedInThisEpochInstallsIt() {
        val created = engine.createVault("/vault/vault.sesame", "Fictional", "fictional".toByteArray())
        holder.adopt(created.session, holder.currentEpoch())
        assertTrue(holder.isUnlocked())
        assertEquals("Example vault", holder.withSession { it.vaultName() })
    }

    @Test
    fun adoptingAfterALockIsRefusedAndClosesTheSession() {
        val created = engine.createVault("/vault/vault.sesame", "Fictional", "fictional".toByteArray())
        val started = holder.currentEpoch()
        holder.lock()
        assertLocked { holder.adopt(created.session, started) }
        assertFalse(holder.isUnlocked())
        assertTrue(engine.createdSessions.single().closed)
    }

    @Test
    fun aBorrowedSessionIsNotReturnedAfterALock() {
        unlock()
        val epoch = holder.currentEpoch()
        assertNotNull(holder.sessionAtEpoch(epoch))
        holder.lock()
        assertLocked { holder.sessionAtEpoch(epoch) }
    }

    @Test
    fun anUnlockListenerRunsOnlyAfterTheSessionIsInstalled() {
        var unlocks = 0
        holder.addUnlockListener {
            unlocks += 1
            holder.withSession { }
        }
        unlock()
        assertEquals(1, unlocks)
        holder.lock()
        assertEquals(1, unlocks)
        unlock()
        assertEquals(2, unlocks)
    }

    @Test
    fun aFailingUnlockListenerStopsNeitherTheOthersNorTheLock() {
        var called = false
        holder.addUnlockListener { throw IllegalStateException() }
        holder.addUnlockListener { called = true }
        unlock()
        assertTrue(called)
        holder.lock()
        assertFalse(holder.isUnlocked())
        assertTrue(engine.sessions.single().closed)
    }

    @Test
    fun aSuccessfulWriteNotifiesTheListenerOnce() {
        var writes = 0
        val writing = SessionHolder(engine, { now }, scheduler, onVaultWrite = { writes += 1 })
        writing.unlock("/vault/vault.sesame", "correct horse".toByteArray())
        writing.withSession {
            it.items(null)
            assertEquals(0, writes)
            it.saveItem(
                ItemDraft(
                    id = null,
                    kind = ItemKind.Login,
                    expectedRevision = null,
                    title = "Example login",
                    folderId = null,
                    tags = emptyList(),
                    fields = emptyList(),
                    secrets = emptyList(),
                    totp = null,
                ),
            )
        }
        assertEquals(1, writes)
    }
}
