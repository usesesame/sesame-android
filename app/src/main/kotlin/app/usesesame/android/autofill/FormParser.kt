package app.usesesame.android.autofill

import android.text.InputType

object FormLimits {
    const val MAX_DEPTH = 64
    const val MAX_NODES = 2048
    const val MAX_TEXT_LENGTH = 256
}

class FormNode<T>(
    val token: T? = null,
    val hints: List<String> = emptyList(),
    val inputType: Int = 0,
    val htmlInputType: String? = null,
    val isFocused: Boolean = false,
    val children: List<FormNode<T>> = emptyList(),
)

sealed interface FormParseResult<out T> {
    data class Found<T>(val username: T?, val password: T) : FormParseResult<T>
    data object NoPasswordField : FormParseResult<Nothing>
    data object TooComplex : FormParseResult<Nothing>
}

object FormParser {
    private val passwordHints = setOf("password", "current-password", "currentpassword")
    private val newPasswordHints = setOf("new-password", "newpassword")
    private val usernameHints = setOf("username", "emailaddress", "email", "current-username")
    private val passwordVariations = setOf(
        InputType.TYPE_TEXT_VARIATION_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
        InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
    )
    private val plainTextVariations = setOf(
        InputType.TYPE_TEXT_VARIATION_NORMAL,
        InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT,
        InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
    )
    private val plainHtmlTypes = setOf("text", "email")

    fun <T> parse(roots: List<FormNode<T>>): FormParseResult<T> {
        val fields = flatten(roots) ?: return FormParseResult.TooComplex
        val passwords = fields.filter { it.token != null && isPassword(it) }
        val password = passwords.firstOrNull { it.isFocused } ?: passwords.firstOrNull()
            ?: return FormParseResult.NoPasswordField
        val passwordToken = password.token ?: return FormParseResult.NoPasswordField
        val fillable = fields.filter { it.token != null }
        val passwordIndex = fillable.indexOf(password)
        val hinted = fillable.filter { !isPassword(it) && hasUsernameHint(it) }
        val username = if (hinted.isNotEmpty()) {
            hinted.firstOrNull { it.isFocused }
                ?: hinted.lastOrNull { fillable.indexOf(it) < passwordIndex }
                ?: hinted.first()
        } else {
            fillable.getOrNull(passwordIndex - 1)?.takeIf { isPlainText(it) }
        }
        return FormParseResult.Found(username?.token, passwordToken)
    }

    private fun <T> flatten(roots: List<FormNode<T>>): List<FormNode<T>>? {
        val ordered = ArrayList<FormNode<T>>()
        val pending = ArrayDeque<Pair<FormNode<T>, Int>>()
        roots.asReversed().forEach { pending.addLast(it to 1) }
        while (pending.isNotEmpty()) {
            val (node, depth) = pending.removeLast()
            if (depth > FormLimits.MAX_DEPTH) return null
            ordered.add(node)
            if (ordered.size > FormLimits.MAX_NODES) return null
            node.children.asReversed().forEach { pending.addLast(it to depth + 1) }
        }
        return ordered
    }

    private fun <T> normalizedHints(node: FormNode<T>): List<String> =
        node.hints.filter { it.length <= FormLimits.MAX_TEXT_LENGTH }
            .map { it.trim().lowercase() }

    private fun <T> isPassword(node: FormNode<T>): Boolean {
        val hints = normalizedHints(node)
        if (hints.any { it in newPasswordHints }) return false
        if (hints.any { it in passwordHints }) return true
        if (htmlType(node) == "password") return true
        val isText = node.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        val variation = node.inputType and InputType.TYPE_MASK_VARIATION
        return isText && variation in passwordVariations
    }

    private fun <T> hasUsernameHint(node: FormNode<T>): Boolean =
        normalizedHints(node).any { it in usernameHints }

    private fun <T> isPlainText(node: FormNode<T>): Boolean {
        val html = htmlType(node)
        if (html != null) return html in plainHtmlTypes
        val isText = node.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT
        if (!isText) return false
        if (node.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) return false
        return node.inputType and InputType.TYPE_MASK_VARIATION in plainTextVariations
    }

    private fun <T> htmlType(node: FormNode<T>): String? =
        node.htmlInputType
            ?.takeIf { it.length <= FormLimits.MAX_TEXT_LENGTH }
            ?.trim()
            ?.lowercase()
}
