package app.usesesame.android.pclink

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.cert.CertificateFactory
import javax.net.ssl.X509ExtendedKeyManager

class PcHttpResponseReaderTest {
    private val transport = PcHttpTransport(
        certificates = object : PcClientCertificateSource {
            override fun keyManager(alias: String, caCertificate: String, leafCertificate: String): X509ExtendedKeyManager =
                error("the parser tests do not use client certificates")
        },
        allowLoopback = true,
        elapsed = { 0L },
    )
    private val deadline = PcDeadline(10_000L, { 0L })

    private fun read(
        raw: String,
        snapshot: Boolean = false,
        sink: ByteArrayOutputStream? = null,
        maxBytes: Long = PC_LINK_MAX_SNAPSHOT_BYTES,
    ) = transport.readResponseForTest(
        input = ByteArrayInputStream(raw.toByteArray(Charsets.US_ASCII)),
        deadline = deadline,
        control = null,
        maxResponseBytes = maxBytes,
        sink = sink,
        snapshot = snapshot,
    )

    @Test
    fun aJsonResponseRequiresExactLengthAndType() {
        val response = read(
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 24\r\n\r\n" +
                """{"v":1,"state":"active"}""",
        )
        assertEquals(24L, response.contentLength)
        assertEquals("""{"v":1,"state":"active"}""", response.body.toString(Charsets.UTF_8))
    }

    @Test
    fun aSnapshotRequiresTheVaultTypeAndExactBytes() {
        val sink = ByteArrayOutputStream()
        val body = "fictional-encrypted-snapshot"
        val response = read(
            "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.sesame.vault\r\nContent-Length: ${body.length}\r\n\r\n$body",
            snapshot = true,
            sink = sink,
        )
        assertEquals(body.length.toLong(), response.contentLength)
        assertArrayEquals(body.toByteArray(), sink.toByteArray())
    }

    @Test
    fun aTruncatedSnapshotIsRejected() {
        assertThrows(PcLinkException::class.java) {
            read(
                "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.sesame.vault\r\nContent-Length: 5\r\n\r\nab",
                snapshot = true,
                sink = ByteArrayOutputStream(),
            )
        }
    }

    @Test
    fun chunkedCompressedAndRedirectResponsesAreRejected() {
        listOf(
            "HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n0\r\n\r\n",
            "HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Length: 0\r\n\r\n",
            "HTTP/1.1 302 Found\r\nLocation: http://example.test/\r\nContent-Length: 0\r\n\r\n",
        ).forEach { raw ->
            assertThrows(PcLinkException::class.java) { read(raw) }
        }
    }

    @Test
    fun duplicateContentLengthIsRejected() {
        assertThrows(PcLinkException::class.java) {
            read("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nContent-Length: 0\r\n\r\n")
        }
    }

    @Test
    fun aSnapshotLargerThanTheCapIsRejectedBeforeReading() {
        assertThrows(PcLinkException::class.java) {
            read(
                "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.sesame.vault\r\nContent-Length: 9000\r\n\r\n",
                snapshot = true,
                sink = ByteArrayOutputStream(),
                maxBytes = 8_192L,
            )
        }
    }

    @Test
    fun aNon200SnapshotErrorBodyIsBoundedAtSixteenKiB() {
        assertThrows(PcLinkException::class.java) {
            read(
                "HTTP/1.1 503 Unavailable\r\nContent-Type: application/json\r\nContent-Length: 20000\r\n\r\n",
                snapshot = true,
            )
        }
    }

    @Test
    fun aSmallStableErrorBodyMapsToTheProtocolError() {
        val error = assertThrows(PcLinkException::class.java) {
            read(
                "HTTP/1.1 423 Locked\r\nContent-Type: application/json\r\nContent-Length: 30\r\n\r\n" +
                    """{"v":1,"error":"vault_locked"}""",
                snapshot = true,
            )
        }
        assertEquals(PcLinkErrorKind.PcLocked, error.kind)
    }

    @Test
    fun thePinTrustManagerMatchesOnlyTheExactCertificateDer() {
        val certificate = CertificateFactory.getInstance("X.509").generateCertificate(
            ByteArrayInputStream(PcWire.decodeCertificate(PcLinkTestData.CA)),
        ) as java.security.cert.X509Certificate
        val pin = PcWire.sha256Hex(certificate.encoded)
        val manager = PcPinnedTrustManager(pin)
        manager.checkServerTrusted(arrayOf(certificate), "ECDSA")
        assertThrows(java.security.cert.CertificateException::class.java) {
            PcPinnedTrustManager("b".repeat(64)).checkServerTrusted(arrayOf(certificate), "ECDSA")
        }
    }
}
