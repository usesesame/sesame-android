package app.usesesame.android.sync

class KeystoreDeviceProtector(
    private val cipher: SyncDeviceCipher = AndroidSyncDeviceCipher(),
) : DeviceProtector {
    override fun protect(plaintext: ByteArray): ByteArray {
        val sealed = cipher.encrypt(plaintext)
        try {
            if (sealed.size < MIN_SEALED_BYTES) throw SyncProtectionException.Unavailable()
            val blob = ByteArray(1 + sealed.size)
            blob[0] = BLOB_VERSION.toByte()
            sealed.copyInto(blob, 1)
            return blob
        } finally {
            sealed.fill(0)
        }
    }

    override fun unprotect(blob: ByteArray): ByteArray {
        if (blob.size < MIN_BLOB_BYTES) throw SyncProtectionException.Malformed()
        val version = blob[0].toInt() and 0xff
        if (version != BLOB_VERSION) throw SyncProtectionException.UnsupportedVersion(version)
        val payload = blob.copyOfRange(1, blob.size)
        try {
            return cipher.decrypt(payload)
        } finally {
            payload.fill(0)
        }
    }

    override fun ensureAvailable() {
        cipher.ensureAvailable()
    }

    override fun createKey() {
        cipher.createKey()
    }

    override fun deleteKey(): Boolean = cipher.deleteKey()

    companion object {
        const val BLOB_VERSION: Int = 1
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val MIN_SEALED_BYTES = IV_BYTES + TAG_BYTES
        private const val MIN_BLOB_BYTES = 1 + MIN_SEALED_BYTES
    }
}
