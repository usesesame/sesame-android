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
    val webScheme: String? = null,
    val webDomain: String? = null,
    val hasHtmlInfo: Boolean = false,
)

data class WebPage(val scheme: String?, val domain: String)

data class WebDocument(val scheme: String?, val domain: String?) {
    fun child(nodeScheme: String?, nodeDomain: String?): WebDocument {
        if (nodeDomain == null) return this
        return WebDocument(nodeScheme?.let(::bounded), bounded(nodeDomain))
    }

    companion object {
        val NONE = WebDocument(null, null)

        private fun bounded(value: String): String = value.takeIf { it.length <= FormLimits.MAX_TEXT_LENGTH } ?: ""
    }
}

sealed interface FormParseResult<out T> {
    data class Found<T>(
        val username: T?,
        val password: T?,
        val page: WebPage? = null,
        val hasWebContent: Boolean = page != null,
    ) : FormParseResult<T>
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
        val hasWebContent = fields.any { it.webDomain != null || it.hasHtmlInfo || it.htmlInputType != null }
        val password = passwords.firstOrNull { it.isFocused } ?: passwords.firstOrNull()
            ?: return usernameFirst(fields, hasWebContent)
        val fillable = fields.filter { it.token != null && sameDocument(it, password) }
        val passwordIndex = fillable.indexOf(password)
        val hinted = fillable.filter { !isPassword(it) && hasUsernameHint(it) }
        val username = if (hinted.isNotEmpty()) {
            hinted.firstOrNull { it.isFocused }
                ?: hinted.lastOrNull { fillable.indexOf(it) < passwordIndex }
                ?: hinted.first()
        } else {
            fillable.getOrNull(passwordIndex - 1)?.takeIf { isPlainText(it) }
        }
        return FormParseResult.Found(username?.token, password.token, pageOf(password), hasWebContent)
    }

    private fun <T> usernameFirst(fields: List<FormNode<T>>, hasWebContent: Boolean): FormParseResult<T> {
        val fillable = fields.filter { it.token != null }
        if (fillable.any { field -> normalizedHints(field).any { it in newPasswordHints } }) {
            return FormParseResult.NoPasswordField
        }
        val username = fillable.firstOrNull { it.isFocused && (hasUsernameHint(it) || htmlType(it) == "email") }
            ?: fillable.firstOrNull { hasUsernameHint(it) }
            ?: return FormParseResult.NoPasswordField
        return FormParseResult.Found(username.token, null, pageOf(username), hasWebContent)
    }

    private fun <T> pageOf(field: FormNode<T>): WebPage? = field.webDomain?.let { WebPage(field.webScheme, it) }

    private fun <T> sameDocument(field: FormNode<T>, password: FormNode<T>): Boolean =
        field.webDomain == password.webDomain && field.webScheme == password.webScheme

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
