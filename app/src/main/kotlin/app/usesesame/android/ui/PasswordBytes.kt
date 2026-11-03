package app.usesesame.android.ui

import java.nio.ByteBuffer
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
    fun replaceWith(text: CharSequence)
}

class LivePasswordText(
    private val current: () -> CharSequence,
    private val wipeCurrent: (CharSequence) -> Unit,
    private val replaceCurrent: (CharSequence) -> Unit = {},
) : PasswordText {
    override val length: Int get() = current().length

    override fun get(index: Int): Char = current()[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        current().subSequence(startIndex, endIndex)

    override fun toString(): String = current().toString()

    override fun wipe() {
        wipeCurrent(current())
    }

    override fun replaceWith(text: CharSequence) {
        wipeCurrent(current())
        replaceCurrent(text)
    }
}

class PasswordInput(internal val initialText: CharSequence = "") {
    private var attached: PasswordText? = null
    private var parked: ByteArray? = null
    internal var afterWipe: (() -> Unit)? = null

    val isEmpty: Boolean get() = (attached?.length ?: 0) == 0 && (parked?.isEmpty() ?: true)

    internal fun attach(text: PasswordText) {
        attached = text
        val held = parked ?: return
        parked = null
        place(text, held)
    }

    fun refill(bytes: ByteArray) {
        val current = attached
        if (current == null) {
            parked?.fill(0)
            parked = bytes
        } else {
            place(current, bytes)
        }
    }

    private fun place(text: PasswordText, bytes: ByteArray) {
        val chars = Charsets.UTF_8.decode(ByteBuffer.wrap(bytes))
        bytes.fill(0)
        text.replaceWith(chars)
        if (chars.hasArray()) chars.array().fill('\u0000')
    }

    internal fun detach(text: PasswordText) {
        text.wipe()
        afterWipe?.invoke()
        if (attached === text) attached = null
    }

    fun park() {
        val current = attached ?: return
        if (current.isEmpty()) return
        parked?.fill(0)
        parked = encodePassword(current)
        current.wipe()
    }

    internal fun <T> inspect(block: (CharSequence) -> T): T? = attached?.let(block)

    fun copyBytes(): ByteArray {
        parked?.let { return it.copyOf() }
        val current = attached ?: return ByteArray(0)
        return encodePassword(current)
    }

    fun consume(): ByteArray {
        val held = parked
        if (held != null) {
            parked = null
            return held
        }
        val current = attached ?: return ByteArray(0)
        val bytes = encodePassword(current)
        current.wipe()
        afterWipe?.invoke()
        return bytes
    }

    fun clear() {
        parked?.fill(0)
        parked = null
        attached?.wipe()
        afterWipe?.invoke()
    }

    fun fill(text: CharSequence): Boolean {
        val current = attached
        if (current == null) {
            parked?.fill(0)
            parked = encodePassword(text)
        } else {
            current.replaceWith(text)
        }
        return true
    }
}
