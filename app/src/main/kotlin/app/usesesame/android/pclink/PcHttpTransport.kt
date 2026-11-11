package app.usesesame.android.pclink

import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.util.Locale
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket

class PcPinMismatchException : CertificateException("server certificate pin mismatch")

class PcHttpTransport(
    private val certificates: PcClientCertificateSource,
    private val allowLoopback: Boolean = false,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 20_000,
) : PcLinkTransport {
    private val permits = java.util.concurrent.Semaphore(1)

    override fun enroll(endpoint: PcEndpoint, pin: String, request: PcEnrollRequest): PcEnrollResponse =
        limited {
            PcWire.parseEnrollResponse(
                postJson(endpoint, pin, null, "/v1/pair/enroll", PcWire.encodeEnroll(request)),
            )
        }

    override fun status(endpoint: PcEndpoint, pin: String, request: PcStatusRequest): PcStatusResponse =
        limited {
            PcWire.parseStatusResponse(
                postJson(endpoint, pin, null, "/v1/pair/status", PcWire.encodeStatus(request)),
            )
        }

    override fun activate(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcActivateRequest,
    ): PcActivateResponse = limited {
        PcWire.parseActivateResponse(
            postJson(endpoint, pin, identity, "/v1/pair/activate", PcWire.encodeActivate(request)),
        )
    }

    override fun commit(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcCommitRequest,
    ): PcCommitResponse = limited {
        PcWire.parseCommitResponse(
            postJson(endpoint, pin, identity, "/v1/pair/commit", PcWire.encodeCommit(request)),
        )
    }

    override fun snapshot(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        linkId: String,
        maxBytes: Long,
        deadline: PcDeadline,
        control: PcTransferControl,
        sink: OutputStream,
    ): Long {
        if (!PcWire.isIdentifier(linkId)) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return limited {
            val response = exchange(
                endpoint = endpoint,
                pin = pin,
                identity = identity,
                path = "/v1/links/$linkId/snapshot",
                body = ByteArray(0),
                contentType = null,
                accept = SNAPSHOT_TYPE,
                maxResponseBytes = maxBytes,
                deadline = deadline,
                control = control,
                sink = sink,
                snapshot = true,
            )
            response.contentLength
        }
    }

    override fun revoke(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcRevokeRequest,
    ): PcRevokeResponse {
        if (!PcWire.isIdentifier(request.linkId)) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        return limited {
            PcWire.parseRevokeResponse(
                postJson(
                    endpoint,
                    pin,
                    identity,
                    "/v1/links/${request.linkId}/revoke",
                    PcWire.encodeRevoke(request),
                ),
            )
        }
    }

    private fun <T> limited(block: () -> T): T {
        if (!permits.tryAcquire()) throw PcLinkException(PcLinkErrorKind.PcUnavailable)
        try {
            return block()
        } finally {
            permits.release()
        }
    }

    private fun postJson(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity?,
        path: String,
        body: String,
    ): String {
        val bytes = body.toByteArray(Charsets.UTF_8)
        if (bytes.size > PC_LINK_MAX_REQUEST_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        try {
            val deadline = PcDeadline(elapsed() + readTimeoutMs + connectTimeoutMs, elapsed)
            val response = exchange(
                endpoint = endpoint,
                pin = pin,
                identity = identity,
                path = path,
                body = bytes,
                contentType = "application/json",
                accept = "application/json",
                maxResponseBytes = PC_LINK_MAX_JSON_BYTES.toLong(),
                deadline = deadline,
                control = null,
                sink = null,
                snapshot = false,
            )
            return response.body.toString(Charsets.UTF_8)
        } finally {
            bytes.fill(0)
        }
    }

    private fun exchange(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity?,
        path: String,
        body: ByteArray,
        contentType: String?,
        accept: String,
        maxResponseBytes: Long,
        deadline: PcDeadline,
        control: PcTransferControl?,
        sink: OutputStream?,
        snapshot: Boolean,
    ): PcResponse {
        if (body.size > PC_LINK_MAX_REQUEST_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (deadline.expired()) throw PcLinkException(PcLinkErrorKind.Unreachable)
        val address = PcEndpointPolicy.resolve(endpoint, allowLoopback)
        var socket: SSLSocket? = null
        try {
            val context = SSLContext.getInstance("TLSv1.3")
            val keyManagers: Array<javax.net.ssl.KeyManager> = identity?.let {
                arrayOf<javax.net.ssl.KeyManager>(
                    certificates.keyManager(it.alias, it.caCertificate, it.leafCertificate),
                )
            } ?: emptyArray()
            context.init(keyManagers, arrayOf(PcPinnedTrustManager(pin)), SecureRandom())
            socket = context.socketFactory.createSocket() as SSLSocket
            control?.attach(socket)
            socket.useClientMode = true
            socket.sslParameters = socket.sslParameters.apply {
                protocols = arrayOf("TLSv1.3")
                endpointIdentificationAlgorithm = null
            }
            socket.connect(
                InetSocketAddress(address, endpoint.port),
                minOf(connectTimeoutMs.toLong(), deadline.remainingMs()).coerceAtLeast(1L).toInt(),
            )
            socket.soTimeout = minOf(readTimeoutMs.toLong(), deadline.remainingMs()).coerceAtLeast(1L).toInt()
            socket.startHandshake()
            if (socket.session.protocol != "TLSv1.3") throw PcLinkException(PcLinkErrorKind.TlsFailed)
            if (control?.isCancelled() == true) throw PcLinkException(PcLinkErrorKind.Cancelled)
            val hostHeader = if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host
            val header = buildString {
                append("POST ").append(path).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append(':').append(endpoint.port).append("\r\n")
                append("Connection: close\r\n")
                append("Cache-Control: no-store\r\n")
                append("Accept: ").append(accept).append("\r\n")
                if (contentType != null) append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(body.size).append("\r\n")
                append("\r\n")
            }.toByteArray(Charsets.US_ASCII)
            if (header.size > MAX_HEADER_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            val output = socket.outputStream
            output.write(header)
            if (body.isNotEmpty()) output.write(body)
            output.flush()
            return readResponse(
                socket.inputStream,
                deadline,
                control,
                maxResponseBytes,
                sink,
                snapshot,
            )
        } catch (error: PcLinkException) {
            throw error
        } catch (error: PcPinMismatchException) {
            throw PcLinkException(PcLinkErrorKind.PinMismatch, error)
        } catch (error: SSLHandshakeException) {
            if (error.causeChain().any { it is PcPinMismatchException }) {
                throw PcLinkException(PcLinkErrorKind.PinMismatch, error)
            }
            throw PcLinkException(PcLinkErrorKind.TlsFailed, error)
        } catch (error: SocketTimeoutException) {
            throw PcLinkException(PcLinkErrorKind.Unreachable, error)
        } catch (error: IOException) {
            throw PcLinkException(PcLinkErrorKind.Unreachable, error)
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.TlsFailed, error)
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun readResponse(
        input: InputStream,
        deadline: PcDeadline,
        control: PcTransferControl?,
        maxResponseBytes: Long,
        sink: OutputStream?,
        snapshot: Boolean,
    ): PcResponse {
        var headerBytes = 0
        val statusLine = readLine(input, deadline) { headerBytes += it }
        headerBytes += statusLine.length + 2
        if (headerBytes > MAX_HEADER_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val parts = statusLine.split(' ', limit = 3)
        if (parts.size < 2 || parts[0] != "HTTP/1.1") {
            throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        val status = parts[1].toIntOrNull() ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input, deadline) { headerBytes += it }
            headerBytes += line.length + 2
            if (headerBytes > MAX_HEADER_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            if (line.isEmpty()) break
            val separator = line.indexOf(':')
            if (separator <= 0) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            val name = line.substring(0, separator).lowercase(Locale.US)
            val value = line.substring(separator + 1).trim()
            if (name.isEmpty() || name.any { it.isWhitespace() }) {
                throw PcLinkException(PcLinkErrorKind.MalformedResponse)
            }
            if (headers.put(name, value) != null) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        }
        if (headers.containsKey("transfer-encoding")) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (headers.containsKey("content-encoding")) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (status in 300..399) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val length = headers["content-length"]?.toLongOrNull()
            ?: throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (length < 0) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        if (status != 200) {
            if (length > PC_LINK_MAX_JSON_BYTES) throw PcLinkException(PcLinkErrorKind.ResponseTooLarge)
            val errorBody = readBody(input, length, deadline, control, null)
            throw statusError(status, errorBody)
        }
        if (length > maxResponseBytes) {
            throw PcLinkException(if (snapshot) PcLinkErrorKind.SnapshotTooLarge else PcLinkErrorKind.ResponseTooLarge)
        }
        if (snapshot) {
            val type = headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(Locale.US)
            if (type != SNAPSHOT_TYPE) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
            if (length <= 0) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
            if (sink == null) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
            readBody(input, length, deadline, control, sink)
            return PcResponse(length, ByteArray(0))
        }
        val type = headers["content-type"]?.substringBefore(';')?.trim()?.lowercase(Locale.US)
        if (type != "application/json") throw PcLinkException(PcLinkErrorKind.MalformedResponse)
        val bytes = readBody(input, length, deadline, control, null)
        return PcResponse(length, bytes)
    }

    private fun readBody(
        input: InputStream,
        length: Long,
        deadline: PcDeadline,
        control: PcTransferControl?,
        sink: OutputStream?,
    ): ByteArray {
        val out = if (sink == null) ByteArrayOutputStream(length.toInt()) else null
        val buffer = ByteArray(READ_CHUNK)
        var remaining = length
        try {
            while (remaining > 0) {
                if (control?.isCancelled() == true) throw PcLinkException(PcLinkErrorKind.Cancelled)
                if (deadline.expired()) throw PcLinkException(PcLinkErrorKind.Unreachable)
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read < 0) throw EOFException()
                if (sink != null) sink.write(buffer, 0, read) else out?.write(buffer, 0, read)
                remaining -= read
            }
        } catch (error: EOFException) {
            throw PcLinkException(PcLinkErrorKind.SnapshotTruncated, error)
        } catch (error: PcLinkException) {
            throw error
        } catch (error: IOException) {
            throw PcLinkException(PcLinkErrorKind.Unreachable, error)
        } finally {
            buffer.fill(0)
        }
        return out?.toByteArray() ?: ByteArray(0)
    }

    private fun readLine(
        input: InputStream,
        deadline: PcDeadline,
        onBytes: (Int) -> Unit,
    ): String {
        val out = ByteArrayOutputStream()
        var sawCarriageReturn = false
        while (true) {
            if (deadline.expired()) throw PcLinkException(PcLinkErrorKind.Unreachable)
            val value = input.read()
            if (value < 0) throw EOFException()
            onBytes(1)
            when {
                value == '\n'.code -> {
                    if (!sawCarriageReturn) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                    return out.toByteArray().toString(Charsets.US_ASCII)
                }
                value == '\r'.code -> {
                    if (sawCarriageReturn) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                    sawCarriageReturn = true
                }
                else -> {
                    if (sawCarriageReturn) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                    if (out.size() >= MAX_HEADER_BYTES) throw PcLinkException(PcLinkErrorKind.MalformedResponse)
                    out.write(value)
                }
            }
        }
    }

    private fun statusError(status: Int, body: ByteArray): PcLinkException {
        val token = runCatching {
            if (body.size <= PC_LINK_MAX_JSON_BYTES) PcWire.parseError(body.toString(Charsets.UTF_8)) else null
        }.getOrNull()
        val kind = when (token) {
            "wrong_vault" -> PcLinkErrorKind.WrongVault
            "invalid_state" -> PcLinkErrorKind.InvalidState
            "vault_locked", "locked" -> PcLinkErrorKind.PcLocked
            "link_revoked", "revoked" -> PcLinkErrorKind.PcRevoked
            "expired" -> PcLinkErrorKind.LinkExpired
            "rate_limited" -> PcLinkErrorKind.LinkRateLimited
            "denied" -> PcLinkErrorKind.PcDenied
            "unknown_link", "unknown" -> PcLinkErrorKind.PcNotFound
            "unavailable" -> PcLinkErrorKind.PcUnavailable
            "malformed" -> PcLinkErrorKind.MalformedResponse
            else -> when (status) {
                400 -> PcLinkErrorKind.MalformedResponse
                403 -> PcLinkErrorKind.PcDenied
                404 -> PcLinkErrorKind.PcNotFound
                409 -> PcLinkErrorKind.InvalidState
                410 -> PcLinkErrorKind.LinkExpired
                423 -> PcLinkErrorKind.PcLocked
                429 -> PcLinkErrorKind.LinkRateLimited
                503 -> PcLinkErrorKind.PcUnavailable
                else -> PcLinkErrorKind.PcUnavailable
            }
        }
        return PcLinkException(kind)
    }

    internal data class PcResponse(
        val contentLength: Long,
        val body: ByteArray,
    )

    internal fun readResponseForTest(
        input: InputStream,
        deadline: PcDeadline,
        control: PcTransferControl?,
        maxResponseBytes: Long,
        sink: OutputStream?,
        snapshot: Boolean,
    ): PcResponse = readResponse(input, deadline, control, maxResponseBytes, sink, snapshot)

    companion object {
        private const val MAX_HEADER_BYTES = 8 * 1024
        private const val READ_CHUNK = 16 * 1024
        private const val SNAPSHOT_TYPE = "application/vnd.sesame.vault"
    }
}

private fun Throwable.causeChain(): Sequence<Throwable> = generateSequence(this) { it.cause }
