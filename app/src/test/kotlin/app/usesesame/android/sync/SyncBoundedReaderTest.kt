package app.usesesame.android.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

class SyncBoundedReaderTest {
    @Test
    fun aBodyAtTheLimitIsAccepted() {
        val body = ByteArray(32) { it.toByte() }
        assertArrayEquals(body, SyncBoundedReader.read(ByteArrayInputStream(body), 32))
    }

    @Test
    fun anEmptyBodyAtAZeroLimitIsAccepted() {
        assertEquals(0, SyncBoundedReader.read(ByteArrayInputStream(ByteArray(0)), 0).size)
    }

    @Test
    fun oneByteOverTheLimitIsRejected() {
        assertThrows(SyncHttpException.TooLarge::class.java) {
            SyncBoundedReader.read(ByteArrayInputStream(ByteArray(33)), 32)
        }
    }

    @Test
    fun aSingleByteOverAZeroLimitIsRejected() {
        assertThrows(SyncHttpException.TooLarge::class.java) {
            SyncBoundedReader.read(ByteArrayInputStream(byteArrayOf(1)), 0)
        }
    }

    @Test
    fun aLargeStreamIsRejectedAfterTheLimit() {
        assertThrows(SyncHttpException.TooLarge::class.java) {
            SyncBoundedReader.read(ByteArrayInputStream(ByteArray(50_000)), 8 * 1024)
        }
    }

    @Test
    fun atMostOneByteBeyondTheLimitIsRead() {
        val source = CountingInputStream(ByteArray(100))
        assertThrows(SyncHttpException.TooLarge::class.java) {
            SyncBoundedReader.read(source, 10)
        }
        assertEquals(11, source.bytesRead)
        assertEquals(10, source.largestRequest)
    }

    @Test
    fun aReadFailureIsPropagated() {
        assertThrows(IOException::class.java) {
            SyncBoundedReader.read(
                object : InputStream() {
                    override fun read(): Int = throw IOException("fictional")
                },
                10,
            )
        }
    }

    @Test
    fun aNegativeLimitIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            SyncBoundedReader.read(ByteArrayInputStream(ByteArray(0)), -1)
        }
    }

    private class CountingInputStream(bytes: ByteArray) : ByteArrayInputStream(bytes) {
        var bytesRead = 0
        var largestRequest = 0

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) bytesRead++
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            largestRequest = maxOf(largestRequest, length)
            val value = super.read(buffer, offset, length)
            if (value > 0) bytesRead += value
            return value
        }
    }
}
