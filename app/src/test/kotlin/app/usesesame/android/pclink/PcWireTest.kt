package app.usesesame.android.pclink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PcWireTest {
    private fun b64(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private val id = PcWire.randomIdentifier()
    private val id2 = PcWire.randomIdentifier()

    @Test
    fun activationAcceptsTheExistingDesktopVaultIdentifier() {
        val desktopVaultId = "629onBLQlMmpPc4H"
        val response = PcWire.parseActivateResponse(
            """{"v":1,"link_id":"$id","vault_id":"$desktopVaultId","vault_name":"Fictional PC Link Vault","state":"pending_commit"}""",
        )
        assertEquals(desktopVaultId, response.vaultId)
        for (invalid in listOf("", "line\nbreak", "x".repeat(129), "\uD800")) {
            assertThrows(PcLinkException::class.java) { PcWire.requireVaultId(invalid) }
        }
    }

    @Test
    fun enrollmentEncodingHasTheFixedFields() {
        val request = PcEnrollRequest(
            enrollmentId = id,
            code = "ABCDEFGHJK",
            label = "Android phone",
            phonePublicKey = b64(ByteArray(65).also { it[0] = 0x04 }),
        )
        assertEquals(
            """{"v":1,"enrollment_id":"$id","code":"ABCDEFGHJK","label":"Android phone","phone_public_key":"${request.phonePublicKey}"}""",
            PcWire.encodeEnroll(request),
        )
    }

    @Test
    fun duplicateAndUnknownFieldsAreRejected() {
        assertThrows(PcLinkException::class.java) {
            PcJson.parseObject("""{"v":1,"v":1}""", setOf("v"))
        }
        assertThrows(PcLinkException::class.java) {
            PcJson.parseObject("""{"v":1,"extra":true}""", setOf("v"))
        }
    }

    @Test
    fun wrongTypesAndTrailingContentAreRejected() {
        assertThrows(PcLinkException::class.java) {
            PcWire.parseCommitResponse("""{"v":"1","state":"active"}""")
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.parseCommitResponse("""{"v":1,"state":"active"} trailing""")
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.parseCommitResponse("""{"v":1.0,"state":"active"}""")
        }
    }

    @Test
    fun versionAndStateAreChecked() {
        assertThrows(PcLinkException::class.java) {
            PcWire.parseCommitResponse("""{"v":2,"state":"active"}""")
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.parseCommitResponse("""{"v":1,"state":"pending_commit"}""")
        }
    }

    @Test
    fun confirmedStatusRequiresTheIssuedCertificateAndPort() {
        val certificate = b64(byteArrayOf(1, 2, 3))
        val ca = b64(byteArrayOf(4, 5, 6))
        val response = PcWire.parseStatusResponse(
            """{"v":1,"state":"confirmed","client_certificate":"$certificate","client_ca":"$ca","retrieval_port":4433}""",
        )
        assertEquals("confirmed", response.state)
        assertEquals(certificate, response.clientCertificate)
        assertEquals(ca, response.clientCa)
        assertEquals(4433, response.retrievalPort)
        assertThrows(PcLinkException::class.java) {
            PcWire.parseStatusResponse(
                """{"v":1,"state":"confirmed","client_certificate":"$certificate","client_ca":"$ca"}""",
            )
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.parseStatusResponse("""{"v":1,"state":"pending_confirmation","client_ca":"$ca"}""")
        }
    }

    @Test
    fun pendingStatusCarriesNoSecretFields() {
        val response = PcWire.parseStatusResponse("""{"v":1,"state":"pending_confirmation"}""")
        assertEquals("pending_confirmation", response.state)
        assertEquals(null, response.clientCertificate)
    }

    @Test
    fun identifiersAreExactlySixteenRandomBytesInCanonicalBase64Url() {
        assertTrue(PcWire.isIdentifier(id))
        assertFalse(PcWire.isIdentifier(id.dropLast(1)))
        assertFalse(PcWire.isIdentifier("$id="))
        assertFalse(PcWire.isIdentifier("a".repeat(22)))
        assertThrows(PcLinkException::class.java) { PcWire.requireIdentifier("not-an-id") }
    }

    @Test
    fun fingerprintsAreSixtyFourLowercaseHexCharacters() {
        val pin = "a".repeat(64)
        assertEquals(pin, PcWire.requireFingerprint(pin))
        assertThrows(PcLinkException::class.java) { PcWire.requireFingerprint("A".repeat(64)) }
        assertThrows(PcLinkException::class.java) { PcWire.requireFingerprint("a".repeat(63)) }
        assertThrows(PcLinkException::class.java) { PcWire.requireFingerprint("g".repeat(64)) }
    }

    @Test
    fun phonePublicKeysAreUncompressedP256Points() {
        val point = ByteArray(65).also { it[0] = 0x04 }
        val encoded = PcWire.publicKey(point)
        assertEquals(encoded, PcWire.requirePublicKey(encoded))
        assertThrows(PcLinkException::class.java) {
            PcWire.publicKey(ByteArray(65))
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.requirePublicKey(b64(ByteArray(64)))
        }
    }

    @Test
    fun pairingCodesUseTheUnambiguousAlphabetAndLength() {
        assertEquals("ABCDEFGHJK", PcWire.requirePairingCode("abcdefghjk".toByteArray()))
        assertThrows(PcLinkException::class.java) {
            PcWire.requirePairingCode("ABCDEFGHI0".toByteArray())
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.requirePairingCode("ABCDEFGHJ".toByteArray())
        }
    }

    @Test
    fun labelsRejectControlsAndLongValues() {
        assertEquals("Android phone", PcWire.requireLabel("  Android phone  "))
        assertThrows(PcLinkException::class.java) { PcWire.requireLabel("") }
        assertThrows(PcLinkException::class.java) { PcWire.requireLabel("a".repeat(65)) }
        assertThrows(PcLinkException::class.java) { PcWire.requireLabel("line\nbreak") }
    }

    @Test
    fun errorBodiesCarryOnlyAStableToken() {
        assertEquals("vault_locked", PcWire.parseError("""{"v":1,"error":"vault_locked"}"""))
        assertThrows(PcLinkException::class.java) {
            PcWire.parseError("""{"v":1,"error":"Vault locked"}""")
        }
        assertThrows(PcLinkException::class.java) {
            PcWire.parseError("""{"v":1,"error":"vault_locked","detail":"secret"}""")
        }
    }

    @Test
    fun responseSizeIsBounded() {
        val large = """{"v":1,"state":"active","x":"${"a".repeat(PC_LINK_MAX_JSON_BYTES)}"}"""
        assertThrows(PcLinkException::class.java) { PcWire.parseCommitResponse(large) }
    }
}
