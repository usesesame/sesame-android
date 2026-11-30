package app.usesesame.android.autofill

import android.app.assist.AssistStructure
import android.view.View
import android.view.autofill.AutofillId

object AssistStructureReader {
    private const val MAX_HINTS_PER_NODE = 16

    private class LimitExceeded : Exception()

    private class Budget {
        var nodes = 0
    }

    fun parse(structure: AssistStructure): FormParseResult<AutofillId> {
        val roots = read(structure) ?: return FormParseResult.TooComplex
        return FormParser.parse(roots)
    }

    fun read(structure: AssistStructure): List<FormNode<AutofillId>>? {
        val budget = Budget()
        return try {
            (0 until structure.windowNodeCount).mapNotNull { index ->
                convert(structure.getWindowNodeAt(index).rootViewNode, 1, budget, WebDocument.NONE)
            }
        } catch (_: LimitExceeded) {
            null
        }
    }

    private fun convert(
        node: AssistStructure.ViewNode,
        depth: Int,
        budget: Budget,
        inherited: WebDocument,
    ): FormNode<AutofillId>? {
        if (depth > FormLimits.MAX_DEPTH) throw LimitExceeded()
        budget.nodes += 1
        if (budget.nodes > FormLimits.MAX_NODES) throw LimitExceeded()
        val document = inherited.child(node.webScheme, node.webDomain)
        val children = (0 until node.childCount).mapNotNull { index ->
            convert(node.getChildAt(index), depth + 1, budget, document)
        }
        if (node.visibility != View.VISIBLE) return null
        val html = node.htmlInfo
        val inputElement = html?.tag.equals("input", ignoreCase = true)
        val attributes = if (inputElement) html?.attributes.orEmpty() else emptyList()
        val htmlType = attributes.firstOrNull { it.first.equals("type", ignoreCase = true) }
            ?.second
            ?.takeIf { it.length <= FormLimits.MAX_TEXT_LENGTH }
        val autocomplete = attributes.firstOrNull { it.first.equals("autocomplete", ignoreCase = true) }
            ?.second
            ?.takeIf { it.length <= FormLimits.MAX_TEXT_LENGTH }
            ?.split(' ')
            .orEmpty()
        val hints = (node.autofillHints.orEmpty().asList() + autocomplete)
            .filter { it.isNotEmpty() && it.length <= FormLimits.MAX_TEXT_LENGTH }
            .take(MAX_HINTS_PER_NODE)
        val fillable = node.autofillType == View.AUTOFILL_TYPE_TEXT
        return FormNode(
            token = if (fillable) node.autofillId else null,
            hints = hints,
            inputType = node.inputType,
            htmlInputType = htmlType,
            hasHtmlInfo = html != null,
            isFocused = node.isFocused,
            children = children,
            webScheme = document.scheme,
            webDomain = document.domain,
        )
    }
}
