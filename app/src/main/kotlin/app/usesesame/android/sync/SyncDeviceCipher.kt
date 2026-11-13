package app.usesesame.android.sync

interface SyncDeviceCipher {
    fun encrypt(plaintext: ByteArray): ByteArray

    fun decrypt(payload: ByteArray): ByteArray

    fun ensureAvailable()

    fun deleteKey(): Boolean
}
