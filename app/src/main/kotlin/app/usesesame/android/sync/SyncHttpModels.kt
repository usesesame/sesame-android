package app.usesesame.android.sync

data class SyncHttpHeader(
    val name: String,
    val value: String,
)

data class SyncHttpRequest(
    val method: String,
    val url: String,
    val headers: List<SyncHttpHeader>,
    val body: ByteArray?,
    val maxResponseBytes: Long,
)

data class SyncHttpResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: ByteArray,
)

sealed class SyncHttpException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class InvalidRequest(message: String) : SyncHttpException(message)

    class InsecureUrl(message: String) : SyncHttpException(message)

    class Offline(cause: Throwable? = null) : SyncHttpException("offline", cause)

    class Timeout(cause: Throwable? = null) : SyncHttpException("timeout", cause)

    class TlsFailure(cause: Throwable? = null) : SyncHttpException("tls failure", cause)

    class TooLarge(maxBytes: Long) : SyncHttpException("response exceeds $maxBytes bytes")

    class Refused(cause: Throwable? = null) : SyncHttpException("connection refused", cause)
}
