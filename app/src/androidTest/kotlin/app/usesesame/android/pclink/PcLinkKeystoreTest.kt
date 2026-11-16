package app.usesesame.android.pclink

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import java.io.File
import java.security.cert.CertificateException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Signature
import java.security.PrivateKey
import java.util.Base64

@RunWith(AndroidJUnit4::class)
class PcLinkKeystoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cipher = AndroidPcLinkCipher()
    private val keys = AndroidPcLinkKeys(cipher)
    private val alias = PcLinkAliases.SIGNING_PREFIX + "keystore-test"
    private val file = File(context.noBackupFilesDir, "pc-link-test/link.bin")

    private fun requireValidationPackage() {
        check(context.packageName == VALIDATION_PACKAGE) {
            "PC link keystore tests require $VALIDATION_PACKAGE"
        }
    }

    @Before
    fun setUp() {
        requireValidationPackage()
        runCatching { keys.deleteSigningKey(alias) }
        runCatching { cipher.deleteKey() }
        file.parentFile?.deleteRecursively()
    }

    @After
    fun tearDown() {
        requireValidationPackage()
        runCatching { keys.deleteSigningKey(alias) }
        runCatching { cipher.deleteKey() }
        file.parentFile?.deleteRecursively()
    }

    @Test
    fun theStoreKeyEncryptsAndDecryptsWithoutPlaintext() {
        val plaintext = "fictional-pc-link-state".toByteArray()
        val aad = "test-aad".toByteArray()
        val encrypted = cipher.encrypt(plaintext, aad)
        assertFalse(encrypted.toString(Charsets.UTF_8).contains("fictional"))
        assertArrayEquals(plaintext, cipher.decrypt(encrypted, aad))
        assertTrue(cipher.hasKey())
    }

    @Test
    fun tamperingIsRejectedByTheStoreKey() {
        val encrypted = cipher.encrypt("fictional".toByteArray(), "aad".toByteArray())
        encrypted[encrypted.size - 1] = (encrypted.last().toInt() xor 1).toByte()
        assertThrows(PcLinkCipherException::class.java) {
            cipher.decrypt(encrypted, "aad".toByteArray())
        }
    }

    @Test
    fun theSigningKeyIsNonexportableAndProducesAnUncompressedP256Point() {
        keys.ensureSigningKey(alias)
        val point = keys.publicPoint(alias)
        assertEquals(65, point.size)
        assertEquals(0x04.toByte(), point[0])
        assertTrue(keys.signingKeyCanSign(alias))
        assertTrue(keys.hasSigningKey(alias))
        val nativeStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = nativeStore.getKey(alias, null) as PrivateKey
        assertNull(privateKey.encoded)
        val digest = MessageDigest.getInstance("SHA-256").digest("fictional TLS transcript".toByteArray())
        val signer = Signature.getInstance("NONEwithECDSA")
        signer.initSign(privateKey)
        signer.update(digest)
        val signature = signer.sign()
        val verifier = Signature.getInstance("NONEwithECDSA")
        verifier.initVerify(nativeStore.getCertificate(alias).publicKey)
        verifier.update(digest)
        assertTrue(verifier.verify(signature))
    }

    @Test
    fun deletingTheSigningKeyLeavesNoUsableMaterial() {
        keys.ensureSigningKey(alias)
        assertTrue(keys.deleteSigningKey(alias))
        assertFalse(keys.hasSigningKey(alias))
        assertFalse(keys.hasAnySigningKey())
    }

    @Test
    fun theProtectedFileStoreRoundTripsAndRejectsTampering() {
        val store = PcLinkFileStore(file, cipher)
        val record = PcLinkRecord(
            active = true,
            linkId = PcWire.randomIdentifier(),
            vaultId = PcWire.randomIdentifier(),
            vaultName = "Example vault",
            desktopPin = "a".repeat(64),
            caCertificate = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3)),
            leafCertificate = Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(4, 5, 6)),
            signingKeyAlias = alias,
            host = "192.168.1.20",
            retrievalPort = 4433,
            pairingPort = 4434,
            scope = null,
            lastRetrievedAt = null,
        )
        store.save(record)
        assertEquals(PcLinkLoad.Linked(record), store.load())
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.Tampered), store.load())
    }

    private companion object {
        const val VALIDATION_PACKAGE = "app.usesesame.passwords.pclinkvalidation"
    }

    @Test
    fun thePinTrustManagerRejectsMissingAndMismatchedCertificates() {
        val manager = PcPinnedTrustManager("a".repeat(64))
        assertThrows(CertificateException::class.java) {
            manager.checkServerTrusted(emptyArray<java.security.cert.X509Certificate>(), "ECDSA")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PcPinnedTrustManager("not-a-pin")
        }
    }
}
