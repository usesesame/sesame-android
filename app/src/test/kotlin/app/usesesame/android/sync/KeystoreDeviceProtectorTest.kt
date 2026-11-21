package app.usesesame.android.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class KeystoreDeviceProtectorTest {
    private val cipher = FakeDeviceCipher()
    private val protector = KeystoreDeviceProtector(cipher)

    @Test
    fun protectWritesTheVersionIvAndCiphertext() {
        val plaintext = byteArrayOf(1, 2, 3)
        val blob = protector.protect(plaintext)
        assertEquals(KeystoreDeviceProtector.BLOB_VERSION, blob[0].toInt())
        assertEquals(1 + cipher.iv.size + plaintext.size + cipher.tag.size, blob.size)
        assertArrayEquals(cipher.iv, blob.copyOfRange(1, 1 + cipher.iv.size))
        assertArrayEquals(
            plaintext,
            blob.copyOfRange(1 + cipher.iv.size, 1 + cipher.iv.size + plaintext.size),
        )
        assertEquals(1, cipher.encryptCalls)
    }

    @Test
    fun protectAndUnprotectRoundTrip() {
        val plaintext = "fictional-device-identity".toByteArray()
        assertArrayEquals(plaintext, protector.unprotect(protector.protect(plaintext)))
    }

    @Test
    fun aShortInputIsRejectedBeforeTheCipherRuns() {
        listOf(0, 1, 28).forEach { size ->
            assertThrows(SyncProtectionException.Malformed::class.java) {
                protector.unprotect(ByteArray(size))
            }
        }
        assertEquals(0, cipher.decryptCalls)
    }

    @Test
    fun theMinimumLengthBlobIsAccepted() {
        val blob = ByteArray(29)
        blob[0] = KeystoreDeviceProtector.BLOB_VERSION.toByte()
        assertArrayEquals(ByteArray(0), protector.unprotect(blob))
    }

    @Test
    fun aWrongVersionIsRejectedBeforeTheCipherRuns() {
        val blob = ByteArray(29)
        blob[0] = 2
        val error = assertThrows(SyncProtectionException.UnsupportedVersion::class.java) {
            protector.unprotect(blob)
        }
        assertEquals(2, error.version)
        assertEquals(0, cipher.decryptCalls)
    }

    @Test
    fun aFailedTagIsReportedAsTampering() {
        cipher.decryptFailure = SyncProtectionException.Tampered()
        assertThrows(SyncProtectionException.Tampered::class.java) {
            protector.unprotect(protector.protect(byteArrayOf(1)))
        }
    }

    @Test
    fun aMissingKeyIsNotReplacedDuringUnprotect() {
        cipher.decryptFailure = SyncProtectionException.KeyInvalidated()
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.unprotect(protector.protect(byteArrayOf(1)))
        }
        cipher.encryptCalls = 0
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.unprotect(ByteArray(29).also { it[0] = 1 })
        }
        assertEquals(0, cipher.encryptCalls)
    }

    @Test
    fun ensureAvailableDelegatesWithoutCreatingAKey() {
        protector.ensureAvailable()
        assertEquals(1, cipher.ensureCalls)
        assertEquals(0, cipher.encryptCalls)
    }

    @Test
    fun ensureAvailableReportsAnInvalidatedKey() {
        cipher.ensureFailure = SyncProtectionException.KeyInvalidated()
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.ensureAvailable()
        }
    }

    @Test
    fun createKeyDelegatesToTheCipherAndNothingElseMakesAKey() {
        protector.protect(byteArrayOf(1))
        protector.ensureAvailable()
        assertEquals(0, cipher.createCalls)
        protector.createKey()
        assertEquals(1, cipher.createCalls)
    }

    @Test
    fun deleteKeyDelegatesToTheCipher() {
        assertTrue(protector.deleteKey())
        assertEquals(1, cipher.deleteCalls)
        assertTrue(cipher.deleted)
    }

    @Test
    fun aShortCipherOutputIsRejected() {
        cipher.encryptResult = ByteArray(27)
        assertThrows(SyncProtectionException.Unavailable::class.java) {
            protector.protect(ByteArray(0))
        }
    }

    @Test
    fun unprotectPassesOnlyThePayloadToTheCipher() {
        val blob = ByteArray(30)
        blob[0] = KeystoreDeviceProtector.BLOB_VERSION.toByte()
        for (index in 1 until blob.size) blob[index] = index.toByte()
        protector.unprotect(blob)
        assertArrayEquals(blob.copyOfRange(1, blob.size), cipher.lastPayload)
        assertFalse(blob.contentEquals(cipher.lastPayload))
    }

    private class FakeDeviceCipher : SyncDeviceCipher {
        val iv = ByteArray(12) { (it + 1).toByte() }
        val tag = ByteArray(16) { 0x5a }
        var encryptCalls = 0
        var decryptCalls = 0
        var ensureCalls = 0
        var createCalls = 0
        var deleteCalls = 0
        var deleted = false
        var decryptFailure: SyncProtectionException? = null
        var ensureFailure: SyncProtectionException? = null
        var encryptResult: ByteArray? = null
        var lastPayload: ByteArray = ByteArray(0)

        override fun encrypt(plaintext: ByteArray): ByteArray {
            encryptCalls++
            return encryptResult ?: (iv + plaintext + tag)
        }

        override fun decrypt(payload: ByteArray): ByteArray {
            decryptCalls++
            lastPayload = payload.copyOf()
            decryptFailure?.let { throw it }
            return payload.copyOfRange(iv.size, payload.size - tag.size)
        }

        override fun ensureAvailable() {
            ensureCalls++
            ensureFailure?.let { throw it }
        }

        override fun createKey() {
            createCalls++
        }

        override fun deleteKey(): Boolean {
            deleteCalls++
            deleted = true
            return true
        }
    }
}
