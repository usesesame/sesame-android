package app.usesesame.android.sync

import java.io.ByteArrayOutputStream
import java.io.InputStream

object SyncBoundedReader {
    fun read(input: InputStream, maxBytes: Long): ByteArray {
        require(maxBytes >= 0) { "maxBytes must not be negative" }
        val out = ByteArrayOutputStream(minOf(maxBytes, READ_CHUNK.toLong()).toInt())
        val buffer = ByteArray(READ_CHUNK)
        var total = 0L
        try {
            while (true) {
                val room = maxBytes - total
                if (room == 0L) {
                    if (input.read() < 0) break
                    throw SyncHttpException.TooLarge(maxBytes)
                }
                val read = input.read(buffer, 0, minOf(room, buffer.size.toLong()).toInt())
                if (read < 0) break
                out.write(buffer, 0, read)
                total += read
            }
        } finally {
            buffer.fill(0)
        }
        return out.toByteArray()
    }

    private const val READ_CHUNK = 8 * 1024
}
