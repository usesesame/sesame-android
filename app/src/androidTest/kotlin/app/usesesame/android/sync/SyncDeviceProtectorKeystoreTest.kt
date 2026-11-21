package app.usesesame.android.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore
import javax.crypto.SecretKey

@RunWith(AndroidJUnit4::class)
class SyncDeviceProtectorKeystoreTest {
    private val alias = "sesame-sync-device-test-v1"
    private val cipher = AndroidSyncDeviceCipher(alias)
    private val protector = KeystoreDeviceProtector(cipher)
    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }

    @Before
    fun setUp() {
        cipher.deleteKey()
    }

    @After
    fun tearDown() {
        cipher.deleteKey()
    }

    @Test
    fun aFirstProtectAndReadWorkWhenNoKeyExistedYet() {
        assertFalse(keyStore.containsAlias(alias))
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.protect("fictional-device-identity".toByteArray())
        }
        assertFalse(keyStore.containsAlias(alias))
        protector.createKey()
        assertTrue(keyStore.containsAlias(alias))
        protector.ensureAvailable()
        val blob = protector.protect("fictional-device-identity".toByteArray())
        assertArrayEquals("fictional-device-identity".toByteArray(), protector.unprotect(blob))
    }

    @Test
    fun aKeyMadeAfterDeleteKeyProtectsAndReads() {
        protector.createKey()
        val old = protector.protect("fictional-device-identity".toByteArray())
        assertTrue(protector.deleteKey())
        assertFalse(keyStore.containsAlias(alias))
        protector.createKey()
        val fresh = protector.protect("fictional-device-identity".toByteArray())
        assertArrayEquals("fictional-device-identity".toByteArray(), protector.unprotect(fresh))
        assertThrows(SyncProtectionException.Tampered::class.java) {
            protector.unprotect(old)
        }
    }

    @Test
    fun createKeyKeepsTheWorkingKey() {
        protector.createKey()
        val blob = protector.protect("fictional-device-identity".toByteArray())
        protector.createKey()
        assertArrayEquals("fictional-device-identity".toByteArray(), protector.unprotect(blob))
    }

    @Test
    fun aProtectedBlobRoundTripsWithTheDocumentedLayout() {
        protector.createKey()
        val plaintext = "fictional-sync-device-identity".toByteArray()
        val blob = protector.protect(plaintext)
        assertEquals(KeystoreDeviceProtector.BLOB_VERSION, blob[0].toInt())
        assertEquals(1 + 12 + plaintext.size + 16, blob.size)
        assertFalse(blob.toString(Charsets.UTF_8).contains("fictional"))
        assertArrayEquals(plaintext, protector.unprotect(blob))
        protector.ensureAvailable()
        assertTrue(keyStore.containsAlias(alias))
    }

    @Test
    fun theKeyIsNonExportable() {
        protector.createKey()
        protector.protect("fictional-device-identity".toByteArray())
        val key = keyStore.getKey(alias, null) as SecretKey
        assertEquals("AES", key.algorithm)
        assertNull(key.encoded)
    }

    @Test
    fun deletingTheKeyInvalidatesTheIdentity() {
        protector.createKey()
        val blob = protector.protect("fictional-device-identity".toByteArray())
        assertTrue(protector.deleteKey())
        assertFalse(keyStore.containsAlias(alias))
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.ensureAvailable()
        }
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.unprotect(blob)
        }
        assertFalse(keyStore.containsAlias(alias))
    }

    @Test
    fun aReplacementKeyDoesNotDecryptTheOldBlob() {
        protector.createKey()
        val blob = protector.protect("fictional-device-identity".toByteArray())
        assertTrue(protector.deleteKey())
        protector.createKey()
        val replacement = protector.protect("fictional-device-identity".toByteArray())
        assertArrayEquals(
            "fictional-device-identity".toByteArray(),
            protector.unprotect(replacement),
        )
        assertThrows(SyncProtectionException.Tampered::class.java) {
            protector.unprotect(blob)
        }
    }

    @Test
    fun aTamperedBlobIsRejected() {
        protector.createKey()
        val blob = protector.protect("fictional-device-identity".toByteArray())
        blob[blob.size - 1] = (blob.last().toInt() xor 1).toByte()
        assertThrows(SyncProtectionException.Tampered::class.java) {
            protector.unprotect(blob)
        }
    }

    @Test
    fun ensureAvailableDoesNotCreateTheKey() {
        assertThrows(SyncProtectionException.KeyInvalidated::class.java) {
            protector.ensureAvailable()
        }
        assertFalse(keyStore.containsAlias(alias))
    }
}
