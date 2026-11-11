package app.usesesame.android.pclink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class PcLinkStorageTest {

    @Test
    fun protectedStatePreservesTheExistingDesktopVaultIdentifier() {
        val expected = record(vaultId = "629onBLQlMmpPc4H")
        assertEquals(expected, PcLinkStateCodec.decode(PcLinkStateCodec.encode(expected)))
    }
    private val directory: File = Files.createTempDirectory("sesame-pc-link-test").toFile()
    private val file = File(directory, "pc-link/link.bin")
    private val cipher = TestPcLinkCipher()
    private val store = PcLinkFileStore(file, cipher)

    private fun record(
        active: Boolean = true,
        linkId: String = PcWire.randomIdentifier(),
        vaultId: String = PcWire.randomIdentifier(),
    ) = PcLinkRecord(
        active = active,
        linkId = linkId,
        vaultId = vaultId,
        vaultName = "Example vault",
        desktopPin = "a".repeat(64),
        caCertificate = base64Url(byteArrayOf(1, 2, 3)),
        leafCertificate = base64Url(byteArrayOf(4, 5, 6)),
        signingKeyAlias = PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier(),
        host = "192.168.1.20",
        retrievalPort = 4433,
        pairingPort = 4434,
        scope = null,
        lastRetrievedAt = 1_700_000_000_000L,
    )

    @Test
    fun aSavedRecordRoundTripsAndTheFileIsEncrypted() {
        val saved = record()
        store.save(saved)
        assertTrue(file.isFile)
        val raw = file.readBytes()
        assertFalse(raw.toString(Charsets.UTF_8).contains("Example vault"))
        assertEquals(PcLinkLoad.Linked(saved), store.load())
        val leftovers = file.parentFile?.listFiles()?.filter { it.name.contains(".tmp-") }.orEmpty()
        assertTrue(leftovers.isEmpty())
    }

    @Test
    fun aMissingFileIsNone() {
        assertEquals(PcLinkLoad.None, store.load())
    }

    @Test
    fun tamperingIsAnExplicitBrokenLink() {
        store.save(record())
        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.Tampered), store.load())
    }

    @Test
    fun anUnsupportedEnvelopeVersionIsNotTreatedAsAbsent() {
        store.save(record())
        val bytes = file.readBytes()
        bytes[8] = 2
        file.writeBytes(bytes)
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.UnsupportedVersion), store.load())
    }

    @Test
    fun aMissingStoreKeyIsBroken() {
        store.save(record())
        cipher.available = false
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.MissingKey), store.load())
    }

    @Test
    fun anInvalidatedStoreKeyIsBroken() {
        store.save(record())
        cipher.invalidated = true
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.InvalidatedKey), store.load())
    }

    @Test
    fun deleteRemovesTheFile() {
        store.save(record())
        assertTrue(store.delete())
        assertFalse(file.exists())
        assertEquals(PcLinkLoad.None, store.load())
    }

    @Test
    fun theCodecRejectsTrailingBytesAndBadIdentifiers() {
        val bytes = PcLinkStateCodec.encode(record())
        val extended = bytes + byteArrayOf(1)
        assertThrows(PcLinkCodecException::class.java) { PcLinkStateCodec.decode(extended) }
        val bad = record(linkId = "not-an-id")
        assertThrows(PcLinkCodecException::class.java) {
            PcLinkStateCodec.decode(PcLinkStateCodec.encode(bad))
        }
    }

    @Test
    fun candidatesArePrivateBoundedAndDeletable() {
        val candidateStore = PcCandidateStore(File(directory, "candidates"), maxBytes = 8)
        val writer = candidateStore.create()
        writer.output().write(byteArrayOf(1, 2, 3))
        writer.finish(3)
        val candidate = PcCandidate(
            id = writer.id,
            sizeBytes = 3,
            receivedAt = 1,
            linkId = PcWire.randomIdentifier(),
            expectedVaultId = PcWire.randomIdentifier(),
            authority = PcAuthority(1, null),
        )
        assertArrayEquals(byteArrayOf(1, 2, 3), candidateStore.read(candidate))
        candidateStore.delete(candidate)
        assertThrows(PcLinkException::class.java) { candidateStore.read(candidate) }
    }

    @Test
    fun anOversizedCandidateIsRejected() {
        val candidateStore = PcCandidateStore(File(directory, "candidates"), maxBytes = 2)
        val writer = candidateStore.create()
        writer.output().write(byteArrayOf(1, 2, 3))
        writer.finish(3)
        val candidate = PcCandidate(
            id = writer.id,
            sizeBytes = 3,
            receivedAt = 1,
            linkId = PcWire.randomIdentifier(),
            expectedVaultId = PcWire.randomIdentifier(),
            authority = PcAuthority(1, null),
        )
        assertThrows(PcLinkException::class.java) { candidateStore.read(candidate) }
    }

    @Test
    fun aCandidateIdCannotEscapeTheDirectory() {
        val candidateStore = PcCandidateStore(File(directory, "candidates"))
        val candidate = PcCandidate(
            id = "../vault.sesame",
            sizeBytes = 1,
            receivedAt = 1,
            linkId = PcWire.randomIdentifier(),
            expectedVaultId = PcWire.randomIdentifier(),
            authority = PcAuthority(1, null),
        )
        assertThrows(PcLinkException::class.java) { candidateStore.read(candidate) }
    }

    private fun base64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private class TestPcLinkCipher : PcLinkCipher {
        private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        var available = true
        var invalidated = false

        override fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray {
            check(available)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(aad)
            return cipher.iv + cipher.doFinal(plaintext)
        }

        override fun decrypt(ciphertext: ByteArray, aad: ByteArray): ByteArray {
            if (!available) throw PcLinkCipherException(PcLinkBrokenReason.MissingKey)
            if (invalidated) throw PcLinkCipherException(PcLinkBrokenReason.InvalidatedKey)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ciphertext.copyOfRange(0, 12)))
            cipher.updateAAD(aad)
            return try {
                cipher.doFinal(ciphertext.copyOfRange(12, ciphertext.size))
            } catch (error: Exception) {
                throw PcLinkCipherException(PcLinkBrokenReason.Tampered, error)
            }
        }
    }
}
