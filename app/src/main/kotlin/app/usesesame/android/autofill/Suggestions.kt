package app.usesesame.android.autofill

import android.content.Intent
import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.LoginSummary

const val MAX_NAMED_SUGGESTIONS = 5

sealed interface Suggestion {
    data object Unlock : Suggestion
    data object Open : Suggestion
    data object OtherLogins : Suggestion
    data class Login(val id: String, val title: String, val username: String) : Suggestion
}

fun suggestionsFor(logins: List<LoginSummary>?): List<Suggestion> {
    if (logins == null) return listOf(Suggestion.Unlock)
    val named = logins.filter { it.likely }.take(MAX_NAMED_SUGGESTIONS)
    if (named.isEmpty()) return listOf(Suggestion.Open)
    return buildList {
        named.forEach {
            add(Suggestion.Login(it.id, RequesterRules.displayText(it.title), RequesterRules.displayText(it.username)))
        }
        if (named.size < logins.size) add(Suggestion.OtherLogins)
    }
}

fun keyboardSuggestions(suggestions: List<Suggestion>, room: Int): List<Suggestion> = when {
    room < 1 -> emptyList()
    suggestions.size <= room -> suggestions
    suggestions.last() is Suggestion.Login || room == 1 -> suggestions.take(room)
    else -> suggestions.take(room - 1) + suggestions.last()
}

fun loginsToOffer(logins: List<LoginSummary>, fillsPassword: Boolean): List<LoginSummary> =
    if (fillsPassword) logins else logins.filter { it.username.isNotEmpty() }

fun suggestedLogin(logins: List<LoginSummary>, suggestedId: String?, onWebsite: Boolean): LoginSummary? =
    logins.firstOrNull { it.id == suggestedId } ?: logins.singleOrNull().takeIf { onWebsite && suggestedId == null }

object SuggestionIntent {
    private const val PACKAGE = "app.usesesame.android.fill.PACKAGE"
    private const val SIGNERS = "app.usesesame.android.fill.SIGNERS"
    private const val ORIGIN = "app.usesesame.android.fill.ORIGIN"
    private const val LOGIN = "app.usesesame.android.fill.LOGIN"

    fun write(intent: Intent, target: FillTarget, loginId: String?): Intent = intent
        .putExtra(PACKAGE, target.packageName)
        .putExtra(SIGNERS, target.signingCertSha256.toTypedArray())
        .putExtra(ORIGIN, target.webOrigin.orEmpty())
        .putExtra(LOGIN, loginId.orEmpty())

    fun requester(intent: Intent): FillTarget? {
        val packageName = intent.getStringExtra(PACKAGE) ?: return null
        val signers = intent.getStringArrayExtra(SIGNERS) ?: return null
        val origin = intent.getStringExtra(ORIGIN) ?: return null
        return FillTarget(packageName, signers.toList(), origin.ifEmpty { null })
    }

    fun loginId(intent: Intent): String? = intent.getStringExtra(LOGIN)?.ifEmpty { null }
}

fun refuseIfRequesterChanged(result: FillContextResult, suggestedTo: FillTarget?): FillContextResult =
    if (result is FillContextResult.Ready && result.requester.target != suggestedTo) {
        FillContextResult.Refused(FillRefusal.RequesterChanged)
    } else {
        result
    }
