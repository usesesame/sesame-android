package app.usesesame.android.session

import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReleaseFlowTest {
    private val engine = FakeVaultEngine()
    private val holder = SessionHolder(
        engine,
        { 0L },
        object : IdleScheduler {
            override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
            override fun cancel() = Unit
        },
    )
    private val target = FillTarget("test.example.login", listOf("ab12"))

    private fun unlockedFlow(): ReleaseFlow {
        holder.unlock("/v", "correct horse".toByteArray())
        return ReleaseFlow(holder)
    }

    @Test
    fun releaseBeginsAndRedeemsWithTheSameTarget() {
        val flow = unlockedFlow()
        val released = flow.release("1", target)
        val session = engine.sessions.single()
        assertEquals(listOf("1" to target), session.begun)
        assertEquals(listOf("ticket-1" to target), session.redeemed)
        assertEquals("pw-for-ticket-1", String(released.password))
    }

    @Test
    fun aWebTargetKeepsItsOriginThroughBothSteps() {
        val flow = unlockedFlow()
        val web = FillTarget("com.android.chrome", listOf("ab12"), "https://login.example.test")
        flow.release("1", web)
        val session = engine.sessions.single()
        assertEquals(listOf("1" to web), session.begun)
        assertEquals(listOf("ticket-1" to web), session.redeemed)
    }

    @Test
    fun theLoginListIsAskedForTheExactTarget() {
        holder.unlock("/v", "correct horse".toByteArray())
        val web = FillTarget("com.android.chrome", listOf("ab12"), "https://login.example.test")
        holder.withSession { it.loginsFor(web, "Example") }
        holder.withSession { it.loginsFor(target, "Example") }
        assertEquals(listOf(web, target), engine.sessions.single().loginsForTargets)
    }

    @Test
    fun releaseRecordsTheItemUse() {
        val flow = unlockedFlow()
        flow.release("1", target)
        assertEquals(listOf("1"), engine.sessions.single().recordedUses)
    }

    @Test
    fun aFailedUseRecordStillReleasesTheLogin() {
        val flow = unlockedFlow()
        engine.sessions.single().recordUseFailure = VaultException(VaultErrorKind.StorageFailed)
        val released = flow.release("1", target)
        assertEquals("pw-for-ticket-1", String(released.password))
        assertTrue(engine.sessions.single().recordedUses.isEmpty())
    }

    @Test
    fun releaseWhileLockedFails() {
        val flow = ReleaseFlow(holder)
        try {
            flow.release("1", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.Locked, error.kind)
        }
    }

    @Test
    fun unknownItemNeverReachesRedeem() {
        val flow = unlockedFlow()
        try {
            flow.release("missing", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ItemNotFound, error.kind)
        }
        assertTrue(engine.sessions.single().redeemed.isEmpty())
    }

    @Test
    fun refusedRedeemPropagates() {
        val flow = unlockedFlow()
        engine.sessions.single().redeemFailure = VaultException(VaultErrorKind.ReleaseRefused)
        try {
            flow.release("1", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ReleaseRefused, error.kind)
        }
    }

    @Test
    fun cancelledFlowDoesNotBeginAnyRelease() {
        val flow = unlockedFlow()
        flow.cancel()
        try {
            flow.release("1", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ReleaseRefused, error.kind)
        }
        assertTrue(engine.sessions.single().begun.isEmpty())
    }

    @Test
    fun cancelWithoutPendingTicketCancelsNothing() {
        val flow = unlockedFlow()
        flow.cancel()
        assertTrue(engine.sessions.single().cancelled.isEmpty())
    }

    @Test
    fun cancelAfterReleaseHasNoTicketLeftToCancel() {
        val flow = unlockedFlow()
        flow.release("1", target)
        flow.cancel()
        assertTrue(engine.sessions.single().cancelled.isEmpty())
    }

    @Test
    fun cancelDuringBeginCancelsTheNewTicketAndRefusesTheRelease() {
        val flow = unlockedFlow()
        val session = engine.sessions.single()
        session.onBegin = { flow.cancel() }
        try {
            flow.release("1", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ReleaseRefused, error.kind)
        }
        assertEquals(listOf("ticket-1"), session.cancelled)
        assertTrue(session.redeemed.isEmpty())
    }

    @Test
    fun cancelDuringRedeemCancelsTheTicketAndDropsTheLogin() {
        val flow = unlockedFlow()
        val session = engine.sessions.single()
        session.onRedeem = { flow.cancel() }
        try {
            flow.release("1", target)
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.ReleaseRefused, error.kind)
        }
        assertEquals(listOf("ticket-1"), session.cancelled)
    }
}
