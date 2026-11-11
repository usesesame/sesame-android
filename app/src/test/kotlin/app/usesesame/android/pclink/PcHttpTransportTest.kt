package app.usesesame.android.pclink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import javax.net.ssl.X509ExtendedKeyManager
import kotlin.concurrent.thread

class PcHttpTransportTest {
    private val transport = PcHttpTransport(
        certificates = object : PcClientCertificateSource {
            override fun keyManager(alias: String, caCertificate: String, leafCertificate: String): X509ExtendedKeyManager =
                error("enrollment does not use a client certificate")
        },
        allowLoopback = true,
        elapsed = { 0L },
    )

    @Test
    fun aPlainHttpServerIsNeverAcceptedAsTls() {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val serving = thread {
            runCatching {
                server.accept().use { socket ->
                    socket.outputStream.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    socket.outputStream.flush()
                }
            }
        }
        try {
            val failure = assertThrows(PcLinkException::class.java) {
                transport.enroll(
                    PcEndpoint("127.0.0.1", server.localPort),
                    "a".repeat(64),
                    PcEnrollRequest(
                        enrollmentId = PcWire.randomIdentifier(),
                        code = "ABCDEFGHJK",
                        label = "Android phone",
                        phonePublicKey = Base64.getUrlEncoder().withoutPadding()
                            .encodeToString(ByteArray(65).also { it[0] = 0x04 }),
                    ),
                )
            }
            assertTrue(
                failure.kind == PcLinkErrorKind.TlsFailed || failure.kind == PcLinkErrorKind.Unreachable,
            )
        } finally {
            runCatching { server.close() }
            serving.join(5_000)
        }
    }

    @Test
    fun aPublicEndpointIsRejectedBeforeConnecting() {
        val failure = assertThrows(PcLinkException::class.java) {
            transport.enroll(
                PcEndpoint("203.0.113.10", 4433),
                "a".repeat(64),
                PcEnrollRequest(
                    enrollmentId = PcWire.randomIdentifier(),
                    code = "ABCDEFGHJK",
                    label = "Android phone",
                    phonePublicKey = Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(ByteArray(65).also { it[0] = 0x04 }),
                ),
            )
        }
        assertEquals(PcLinkErrorKind.PublicEndpoint, failure.kind)
    }
}
