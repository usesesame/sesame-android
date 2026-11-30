package app.usesesame.android.sync

interface DeviceProtector {
    fun protect(plaintext: ByteArray): ByteArray

    fun unprotect(blob: ByteArray): ByteArray

    fun ensureAvailable()

    fun createKey()

    fun deleteKey(): Boolean
}

sealed class SyncProtectionException(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    class KeyInvalidated(cause: Throwable? = null) : SyncProtectionException("key invalidated", cause)

    class UnsupportedVersion(val version: Int) : SyncProtectionException("unsupported version $version")

    class Malformed : SyncProtectionException("malformed protected data")

    class Tampered(cause: Throwable? = null) : SyncProtectionException("authentication failed", cause)

    class Unavailable(cause: Throwable? = null) : SyncProtectionException("protection unavailable", cause)
}
