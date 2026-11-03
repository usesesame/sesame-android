package app.usesesame.android.ui

import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.InputStream

const val MAX_ATTACHMENT_BYTES = 5 * 1024 * 1024

fun readAttachment(stream: InputStream): ByteArray {
    val buffer = ByteArray(MAX_ATTACHMENT_BYTES + 1)
    var length = 0
    try {
        while (length < buffer.size) {
            val read = stream.read(buffer, length, buffer.size - length)
            if (read < 0) break
            if (read == 0) {
                val byte = stream.read()
                if (byte < 0) break
                buffer[length++] = byte.toByte()
            } else length += read
        }
        if (length > MAX_ATTACHMENT_BYTES) throw VaultException(VaultErrorKind.TooLarge)
        return buffer.copyOf(length)
    } finally {
        buffer.fill(0)
    }
}
