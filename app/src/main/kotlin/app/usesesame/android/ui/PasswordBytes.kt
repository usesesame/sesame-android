package app.usesesame.android.ui

import java.nio.CharBuffer

fun encodePassword(text: CharSequence): ByteArray {
    val chars = CharArray(text.length) { text[it] }
    val encoded = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
    val bytes = ByteArray(encoded.remaining())
    encoded.get(bytes)
    chars.fill('\u0000')
    if (encoded.hasArray()) encoded.array().fill(0)
    return bytes
}

interface PasswordText : CharSequence {
    fun wipe()
}

class PasswordInput(internal val initialText: CharSequence = "") {
    private var attached: PasswordText? = null

    val isEmpty: Boolean get() = (attached?.length ?: 0) == 0

    internal fun attach(text: PasswordText) {
        attached = text
    }

    internal fun detach(text: PasswordText) {
        text.wipe()
        if (attached === text) attached = null
    }

    fun consume(): ByteArray {
        val current = attached ?: return ByteArray(0)
        val bytes = encodePassword(current)
        current.wipe()
        return bytes
    }

    fun clear() {
        attached?.wipe()
    }
}
