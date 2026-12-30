package app.usesesame.android.ui

import androidx.compose.ui.MotionDurationScale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LockBehindDoorTest {
    private class Pace(override val scaleFactor: Float) : MotionDurationScale

    private val locks = AtomicInteger()

    private suspend fun lockAt(pace: Float): Long {
        val start = System.nanoTime()
        withContext(Pace(pace)) { coroutineScope { lockBehind(DoorState()) { locks.incrementAndGet() } } }
        return (System.nanoTime() - start) / 1_000_000
    }

    @Test
    fun aTapOnLockLocksOnceAfterThePageFades() = runBlocking {
        assertTrue(lockAt(pace = 1f) >= 100)
        assertEquals(1, locks.get())
    }

    @Test
    fun leavingTheAppDuringTheFadeStillLocks() = runBlocking {
        val screen = CoroutineScope(coroutineContext + Job())
        screen.lockBehind(DoorState()) { locks.incrementAndGet() }
        assertEquals(0, locks.get())
        screen.coroutineContext.job.cancelAndJoin()
        assertEquals(1, locks.get())
    }

    @Test
    fun withoutADoorItLocksAtOnce() = runBlocking {
        lockBehind(null) { locks.incrementAndGet() }
        assertEquals(1, locks.get())
    }

    @Test
    fun animationsTurnedOffLockAtOnceAndSlowOnesDoNotHoldTheLockBack() = runBlocking {
        assertTrue(lockAt(pace = 0f) < 100)
        assertTrue(lockAt(pace = 10f) < 1_000)
        assertEquals(2, locks.get())
    }
}
