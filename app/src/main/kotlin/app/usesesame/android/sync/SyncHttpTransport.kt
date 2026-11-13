package app.usesesame.android.sync

import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

interface SyncConnectionFactory {
    fun open(url: URL): HttpURLConnection
}

interface SyncHttp {
    fun execute(request: SyncHttpRequest): SyncHttpResponse
}

class SyncHttpTransport(
    private val allowLoopback: Boolean = false,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 30_000,
    private val connectionFactory: SyncConnectionFactory = PlatformConnectionFactory(),
) : SyncHttp {
    override fun execute(request: SyncHttpRequest): SyncHttpResponse {
        val url = SyncUrlPolicy.parse(request.url, allowLoopback)
        if (request.maxResponseBytes < 0) throw SyncHttpException.InvalidRequest("negative body limit")
        val method = request.method.uppercase(Locale.US)
        if (method !in METHODS) throw SyncHttpException.InvalidRequest("method is not allowed")
        if (request.body != null && method !in METHODS_WITH_BODY) {
            throw SyncHttpException.InvalidRequest("method does not take a body")
        }
        validateHeaders(request.headers)
        val connection = try {
            connectionFactory.open(url)
        } catch (error: IOException) {
            throw SyncHttpException.Offline(error)
        }
        try {
            connection.connectTimeout = connectTimeoutMs
            connection.readTimeout = readTimeoutMs
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.doInput = true
            connection.requestMethod = method
            connection.setRequestProperty("Accept-Encoding", "identity")
            request.headers.forEach { connection.setRequestProperty(it.name, it.value) }
            val body = request.body
            if (body != null) {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val headers = responseHeaders(connection)
            val declaredLength = connection.contentLengthLong
            val hasResponseBody = method != "HEAD" && status != 204 && status != 304 && status !in 100..199
            if (hasResponseBody && declaredLength > request.maxResponseBytes) {
                throw SyncHttpException.TooLarge(request.maxResponseBytes)
            }
            val stream = when {
                !hasResponseBody -> null
                status >= 400 -> connection.errorStream
                else -> connection.inputStream
            }
            val responseBody = if (stream == null) {
                ByteArray(0)
            } else {
                stream.use { SyncBoundedReader.read(it, request.maxResponseBytes) }
            }
            return SyncHttpResponse(status, headers, responseBody)
        } catch (error: SyncHttpException) {
            throw error
        } catch (error: SocketTimeoutException) {
            throw SyncHttpException.Timeout(error)
        } catch (error: SSLException) {
            throw SyncHttpException.TlsFailure(error)
        } catch (error: ConnectException) {
            throw SyncHttpException.Refused(error)
        } catch (error: IOException) {
            throw SyncHttpException.Offline(error)
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    private fun responseHeaders(connection: HttpURLConnection): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        connection.headerFields.forEach { (name, values) ->
            if (name != null && !values.isNullOrEmpty()) {
                headers[name.lowercase(Locale.US)] = values.joinToString(", ")
            }
        }
        return headers
    }

    private fun validateHeaders(headers: List<SyncHttpHeader>) {
        val seen = HashSet<String>()
        headers.forEach { header ->
            val name = header.name
            if (name.isEmpty() || !name.all(::isTokenChar)) {
                throw SyncHttpException.InvalidRequest("header name is invalid")
            }
            val lower = name.lowercase(Locale.US)
            if (lower in RESERVED_HEADERS || !seen.add(lower)) {
                throw SyncHttpException.InvalidRequest("header is not allowed")
            }
            if (header.value.any { it == '\r' || it == '\n' || it.code !in 0x20..0x7e }) {
                throw SyncHttpException.InvalidRequest("header value is invalid")
            }
        }
    }

    private fun isTokenChar(value: Char): Boolean =
        value in 'a'..'z' || value in 'A'..'Z' || value in '0'..'9' ||
            value in "!#$%&'*+-.^_`|~"

    companion object {
        private val METHODS = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE")
        private val METHODS_WITH_BODY = setOf("POST", "PUT", "PATCH", "DELETE")
        private val RESERVED_HEADERS = setOf(
            "accept-encoding",
            "connection",
            "content-length",
            "cookie",
            "expect",
            "host",
            "transfer-encoding",
            "upgrade",
        )
    }
}

private class PlatformConnectionFactory : SyncConnectionFactory {
    override fun open(url: URL): HttpURLConnection =
        if (url.protocol.equals("https", ignoreCase = true)) {
            url.openConnection() as HttpsURLConnection
        } else {
            url.openConnection() as HttpURLConnection
        }
}
