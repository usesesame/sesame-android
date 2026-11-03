package app.usesesame.android.ui

import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class AttachmentReaderTest {
    @Test
    fun readsWithinTheLimitAndRejectsExcess() {
        assertArrayEquals(byteArrayOf(1, 2), readAttachment(ByteArrayInputStream(byteArrayOf(1, 2))))
        try {
            readAttachment(ByteArrayInputStream(ByteArray(MAX_ATTACHMENT_BYTES + 1)))
            fail("oversized attachment accepted")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.TooLarge, error.kind)
        }
    }
    @Test
    fun aReadFailureWipesTheWorkingBuffer() {
        var seen: ByteArray? = null
        val stream = object : java.io.InputStream() {
            override fun read(): Int = throw java.io.IOException()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                seen = buffer
                buffer[offset] = 42
                throw java.io.IOException()
            }
        }
        try { readAttachment(stream); fail("read succeeded") } catch (_: java.io.IOException) { }
        assertEquals(0, seen!!.count { it != 0.toByte() })
    }

}
