package app.usesesame.android.clipboard

import java.io.File
import java.io.IOException

private const val MAX_TOKEN_LENGTH = 64
private const val MAX_FILE_BYTES = 256L
private const val BLIND_CLEARED = "1"
private val tokenPattern = Regex("[A-Za-z0-9-]{1,$MAX_TOKEN_LENGTH}")

class PendingClipFile(private val file: File) : PendingClipStore {
    override fun load(): PendingClip? {
        val parsed = try {
            if (!file.isFile || file.length() > MAX_FILE_BYTES) null else parse(file.readText(Charsets.US_ASCII))
        } catch (_: IOException) {
            null
        }
        if (parsed == null && file.exists()) file.delete()
        return parsed
    }

    override fun save(clip: PendingClip): Boolean {
        if (!tokenPattern.matches(clip.token)) return false
        val temporary = File(file.parentFile, "${file.name}.tmp")
        return try {
            file.parentFile?.mkdirs()
            temporary.writeText(format(clip), Charsets.US_ASCII)
            if (temporary.renameTo(file)) {
                true
            } else {
                temporary.delete()
                false
            }
        } catch (_: IOException) {
            temporary.delete()
            false
        }
    }

    override fun remove() {
        file.delete()
    }

    private fun parse(text: String): PendingClip? {
        val lines = text.split('\n')
        val blindCleared = when {
            lines.size == 4 && lines[3].isEmpty() -> false
            lines.size == 5 && lines[3] == BLIND_CLEARED && lines[4].isEmpty() -> true
            else -> return null
        }
        val token = lines[0].takeIf { tokenPattern.matches(it) } ?: return null
        val deadline = lines[1].toLongOrNull() ?: return null
        val boot = lines[2].toLongOrNull() ?: return null
        return PendingClip(token, deadline, boot, blindCleared)
    }

    private fun format(clip: PendingClip): String =
        "${clip.token}\n${clip.deadline}\n${clip.boot}\n" + if (clip.blindCleared) "$BLIND_CLEARED\n" else ""
}
