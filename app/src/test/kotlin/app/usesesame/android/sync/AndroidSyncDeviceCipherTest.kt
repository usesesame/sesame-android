package app.usesesame.android.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.Key
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import javax.crypto.spec.SecretKeySpec

class AndroidSyncDeviceCipherTest {
    private val slot = MemorySlot()
    private val cipher = AndroidSyncDeviceCipher(slot)
    private val plaintext = "fictional-sync-device-identity".toByteArray()

    @Test
    fun aMissingKeyIsReportedAndNeitherAvailabilityNorEncryptionMakesOne() {
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.ensureAvailable() }
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.encrypt(plaintext) }
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.decrypt(ByteArray(40)) }
        assertFalse(slot.exists())
        assertEquals(0, slot.generated)
    }

    @Test
    fun createKeyMakesAKeyThatProtectsAndReads() {
        cipher.createKey()
        cipher.ensureAvailable()
        assertArrayEquals(plaintext, cipher.decrypt(cipher.encrypt(plaintext)))
        assertEquals(1, slot.generated)
    }

    @Test
    fun createKeyKeepsAWorkingKey() {
        cipher.createKey()
        val sealed = cipher.encrypt(plaintext)
        cipher.createKey()
        assertEquals(1, slot.generated)
        assertArrayEquals(plaintext, cipher.decrypt(sealed))
    }

    @Test
    fun createKeyReplacesAKeyTheKeystoreCannotUse() {
        slot.broken = true
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.ensureAvailable() }
        cipher.createKey()
        assertEquals(1, slot.deleted)
        assertArrayEquals(plaintext, cipher.decrypt(cipher.encrypt(plaintext)))
    }

    @Test
    fun deletingTheKeyReportsTheLostKeyForOldData() {
        cipher.createKey()
        val sealed = cipher.encrypt(plaintext)
        assertTrue(cipher.deleteKey())
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.decrypt(sealed) }
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) { cipher.ensureAvailable() }
        assertEquals(1, slot.generated)
    }

    @Test
    fun aKeyMadeAfterDeletionCannotOpenOldData() {
        cipher.createKey()
        val sealed = cipher.encrypt(plaintext)
        assertTrue(cipher.deleteKey())
        cipher.createKey()
        assertThrows(SyncProtectionException.Tampered::class.java) { cipher.decrypt(sealed) }
    }

    private class MemorySlot : SyncKeySlot {
        private var key: Key? = null
        var broken = false
        var generated = 0
        var deleted = 0

        override fun exists(): Boolean = broken || key != null

        override fun key(): Key? {
            if (broken) throw UnrecoverableKeyException("fictional broken key")
            return key
        }

        override fun generate() {
            generated++
            key = SecretKeySpec(ByteArray(32).also(SecureRandom()::nextBytes), "AES")
        }

        override fun delete() {
            deleted++
            broken = false
            key = null
        }
    }
}
