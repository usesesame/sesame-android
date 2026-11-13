package app.usesesame.android.sync

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLHandshakeException

class SyncHttpTransportTest {
    @Test
    fun aResponseCarriesStatusHeadersAndBody() {
        val connection = FakeHttpsConnection().apply {
            status = 429
            body = """{"error":"rate_limited"}""".toByteArray()
            headers = linkedMapOf(
                "Content-Type" to listOf("application/json"),
                "Retry-After" to listOf("3"),
            )
        }
        val response = transport(connection).execute(request())
        assertEquals(429, response.status)
        assertEquals("application/json", response.headers["content-type"])
        assertEquals("3", response.headers["retry-after"])
        assertArrayEquals("""{"error":"rate_limited"}""".toByteArray(), response.body)
    }

    @Test
    fun requestConfigurationDisablesRedirectsAndCaches() {
        val connection = FakeHttpsConnection()
        val body = "fictional-request".toByteArray()
        val transport = SyncHttpTransport(
            connectionFactory = factory(connection),
        )
        transport.execute(
            request(
                headers = listOf(SyncHttpHeader("X-Sesame-Device", "phone")),
                body = body,
            ),
        )
        assertFalse(connection.instanceFollowRedirects)
        assertFalse(connection.useCaches)
        assertEquals(15_000, connection.connectTimeout)
        assertEquals(30_000, connection.readTimeout)
        assertEquals("POST", connection.requestMethod)
        assertEquals("identity", connection.requestHeaders["Accept-Encoding"])
        assertEquals("phone", connection.requestHeaders["X-Sesame-Device"])
        assertArrayEquals(body, connection.writtenBody)
        assertTrue(connection.disconnected)
    }

    @Test
    fun aBodyOverTheDeclaredLimitIsRejectedBeforeItIsRead() {
        val connection = FakeHttpsConnection().apply {
            body = ByteArray(10)
            declaredLength = 10
        }
        assertThrows(SyncHttpException.TooLarge::class.java) {
            transport(connection).execute(request(maxResponseBytes = 4))
        }
        assertTrue(connection.disconnected)
    }

    @Test
    fun anUnknownLengthBodyOverTheLimitIsRejected() {
        val connection = FakeHttpsConnection().apply {
            body = ByteArray(5)
            declaredLength = -1
        }
        assertThrows(SyncHttpException.TooLarge::class.java) {
            transport(connection).execute(request(maxResponseBytes = 4))
        }
    }

    @Test
    fun aBodyAtTheLimitIsAccepted() {
        val connection = FakeHttpsConnection().apply { body = ByteArray(4) }
        val response = transport(connection).execute(request(maxResponseBytes = 4))
        assertEquals(4, response.body.size)
    }

    @Test
    fun aHeadResponseIsNotBoundedByTheDeclaredLength() {
        val connection = FakeHttpsConnection().apply {
            body = ByteArray(0)
            declaredLength = 1_000
        }
        val response = transport(connection).execute(
            request(method = "HEAD", body = null, maxResponseBytes = 4),
        )
        assertEquals(200, response.status)
        assertEquals(0, response.body.size)
    }

    @Test
    fun theDefaultFactorySendsALoopbackHttpRequest() {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/v1/sync") { exchange ->
            val received = exchange.requestBody.use { it.readBytes() }
            exchange.responseHeaders.add("X-Reply", "fictional")
            exchange.sendResponseHeaders(200, received.size.toLong())
            exchange.responseBody.use { it.write(received) }
        }
        server.start()
        try {
            val body = "fictional-request".toByteArray()
            val response = SyncHttpTransport(allowLoopback = true).execute(
                request(
                    url = "http://127.0.0.1:${server.address.port}/v1/sync",
                    body = body,
                ),
            )
            assertEquals(200, response.status)
            assertEquals("fictional", response.headers["x-reply"])
            assertArrayEquals(body, response.body)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun aGetWithoutABodySendsNoBody() {
        val connection = FakeHttpsConnection()
        val response = transport(connection).execute(request(method = "GET", body = null))
        assertEquals(200, response.status)
        assertEquals("GET", connection.requestMethod)
        assertEquals(0, connection.writtenBody.size)
    }

    @Test
    fun httpToAPublicHostIsRejectedBeforeTheConnectionIsOpened() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            transport.execute(request(url = "http://sync.example.test/v1/sync"))
        }
    }

    @Test
    fun httpLoopbackIsAllowedOnlyWhenTheFlagIsSet() {
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            transport(FakeHttpsConnection()).execute(request(url = "http://127.0.0.1:8080/v1/sync"))
        }
        val response = SyncHttpTransport(
            allowLoopback = true,
            connectionFactory = factory(FakeHttpsConnection()),
        ).execute(request(url = "http://127.0.0.1:8080/v1/sync"))
        assertEquals(200, response.status)
    }

    @Test
    fun ioFailuresMapToTypedErrors() {
        val failures: List<Pair<IOException, Class<out SyncHttpException>>> = listOf(
            SocketTimeoutException("fictional") to SyncHttpException.Timeout::class.java,
            SSLHandshakeException("fictional") to SyncHttpException.TlsFailure::class.java,
            ConnectException("fictional") to SyncHttpException.Refused::class.java,
            UnknownHostException("fictional") to SyncHttpException.Offline::class.java,
            IOException("fictional") to SyncHttpException.Offline::class.java,
        )
        failures.forEach { (failure, expected) ->
            val connection = FakeHttpsConnection().apply { this.failure = failure }
            val thrown = assertThrows(SyncHttpException::class.java) {
                transport(connection).execute(request())
            }
            assertTrue(failure.toString(), expected.isInstance(thrown))
        }
    }

    @Test
    fun aBodyReadTimeoutMapsToTimeout() {
        val connection = FakeHttpsConnection().apply {
            bodyFailure = SocketTimeoutException("fictional")
        }
        assertThrows(SyncHttpException.Timeout::class.java) {
            transport(connection).execute(request())
        }
    }

    @Test
    fun aBodyReadFailureMapsToOffline() {
        val connection = FakeHttpsConnection().apply {
            bodyFailure = IOException("fictional")
        }
        assertThrows(SyncHttpException.Offline::class.java) {
            transport(connection).execute(request())
        }
    }

    @Test
    fun cookiesAndInjectedHeadersAreRejected() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        listOf(
            listOf(SyncHttpHeader("Cookie", "fictional=1")),
            listOf(SyncHttpHeader("Host", "sync.example.test")),
            listOf(SyncHttpHeader("Content-Length", "3")),
            listOf(SyncHttpHeader("Accept-Encoding", "gzip")),
            listOf(SyncHttpHeader("X-Test", "a\r\nX-Evil: b")),
            listOf(SyncHttpHeader("X-Test", "a"), SyncHttpHeader("x-test", "b")),
        ).forEach { headers ->
            assertThrows(SyncHttpException.InvalidRequest::class.java) {
                transport.execute(request(headers = headers))
            }
        }
    }

    @Test
    fun aDisallowedMethodIsRejected() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        assertThrows(SyncHttpException.InvalidRequest::class.java) {
            transport.execute(request(method = "TRACE"))
        }
    }

    @Test
    fun aGetWithABodyIsRejected() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        assertThrows(SyncHttpException.InvalidRequest::class.java) {
            transport.execute(request(method = "GET", body = byteArrayOf(1)))
        }
    }

    @Test
    fun aNegativeLimitIsRejected() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        assertThrows(SyncHttpException.InvalidRequest::class.java) {
            transport.execute(request(maxResponseBytes = -1))
        }
    }

    @Test
    fun aNonHttpsSchemeIsRejected() {
        val transport = SyncHttpTransport(
            connectionFactory = neverOpened(),
        )
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            transport.execute(request(url = "ftp://sync.example.test/v1/sync"))
        }
    }

    private fun transport(connection: FakeHttpsConnection): SyncHttpTransport =
        SyncHttpTransport(connectionFactory = factory(connection))

    private fun factory(connection: FakeHttpsConnection): SyncConnectionFactory =
        object : SyncConnectionFactory {
            override fun open(url: URL): HttpURLConnection = connection
        }

    private fun neverOpened(): SyncConnectionFactory =
        object : SyncConnectionFactory {
            override fun open(url: URL): HttpURLConnection = error("connection must not open")
        }

    private fun request(
        url: String = "https://sync.example.test/v1/sync",
        method: String = "POST",
        headers: List<SyncHttpHeader> = emptyList(),
        body: ByteArray? = "fictional-request".toByteArray(),
        maxResponseBytes: Long = 1024,
    ): SyncHttpRequest = SyncHttpRequest(method, url, headers, body, maxResponseBytes)

    private class FakeHttpsConnection : HttpsURLConnection(URL("https://sync.example.test/v1/sync")) {
        var status: Int = 200
        var body: ByteArray = ByteArray(0)
        var declaredLength: Long? = null
        var headers: MutableMap<String, List<String>> = LinkedHashMap()
        var failure: IOException? = null
        var bodyFailure: IOException? = null
        var disconnected: Boolean = false
        var writtenBody: ByteArray = ByteArray(0)
        val requestHeaders: MutableMap<String, String> = LinkedHashMap()

        override fun connect() {
            failure?.let { throw it }
        }

        override fun disconnect() {
            disconnected = true
        }

        override fun usingProxy(): Boolean = false

        override fun getCipherSuite(): String = "TLS_AES_128_GCM_SHA256"

        override fun getLocalCertificates(): Array<Certificate>? = null

        override fun getServerCertificates(): Array<Certificate>? = null

        override fun setRequestProperty(key: String, value: String) {
            requestHeaders[key] = value
        }

        override fun addRequestProperty(key: String, value: String) {
            requestHeaders[key] = requestHeaders[key]?.let { "$it, $value" } ?: value
        }

        override fun getRequestProperty(key: String): String? = requestHeaders[key]

        override fun getHeaderFields(): MutableMap<String, List<String>> = headers

        override fun getContentLengthLong(): Long = declaredLength ?: body.size.toLong()

        override fun getResponseCode(): Int {
            connect()
            return status
        }

        override fun getInputStream(): InputStream {
            connect()
            if (status >= 400) throw FileNotFoundException("fictional")
            return bodyStream()
        }

        override fun getErrorStream(): InputStream? = if (status >= 400) bodyStream() else null

        override fun getOutputStream(): OutputStream = object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                writtenBody = toByteArray()
            }
        }

        private fun bodyStream(): InputStream = object : ByteArrayInputStream(body) {
            override fun read(): Int {
                bodyFailure?.let { throw it }
                return super.read()
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                bodyFailure?.let { throw it }
                return super.read(buffer, offset, length)
            }
        }
    }
}
