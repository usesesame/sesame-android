package app.usesesame.android.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.view.autofill.AutofillId

sealed interface FillRefusal {
    data object NoPasswordField : FillRefusal
    data object TooComplex : FillRefusal
    data class UnsafeRequester(val reason: RefusalReason) : FillRefusal
    data object UnknownWebsite : FillRefusal
    data object NotARecognisedBrowser : FillRefusal
    data object BrowserSignerNotListed : FillRefusal
    data object RequesterChanged : FillRefusal
}

sealed interface FillContextResult {
    class Ready(
        val requester: Requester,
        val usernameId: AutofillId?,
        val passwordId: AutofillId?,
    ) : FillContextResult

    data class Refused(val refusal: FillRefusal) : FillContextResult
}

fun interface WebOriginRule {
    fun normalize(scheme: String, domain: String): WebSite?
}

object RustWebOriginRule : WebOriginRule {
    override fun normalize(scheme: String, domain: String): WebSite? =
        runCatching { uniffi.sesame_mobile.webOrigin(scheme, domain) }
            .getOrNull()
            ?.let { WebSite(it.origin, it.host) }
}

sealed interface FillDecision<out T> {
    class Ready<T>(val requester: Requester, val username: T?, val password: T?) : FillDecision<T>
    data class Refused(val refusal: FillRefusal) : FillDecision<Nothing>
}

object FillRules {
    fun <T> decide(
        form: FormParseResult<T>,
        requester: RequesterResult,
        origins: WebOriginRule,
        browsers: Map<String, Set<String>> = KnownBrowsers.SIGNERS,
    ): FillDecision<T> {
        val found = when (form) {
            is FormParseResult.Found -> form
            FormParseResult.NoPasswordField -> return FillDecision.Refused(FillRefusal.NoPasswordField)
            FormParseResult.TooComplex -> return FillDecision.Refused(FillRefusal.TooComplex)
        }
        val allowed = when (requester) {
            is RequesterResult.Refused -> return FillDecision.Refused(FillRefusal.UnsafeRequester(requester.reason))
            is RequesterResult.Allowed -> requester.requester
        }
        val app = Requester(allowed.target.copy(webOrigin = null), allowed.label)
        when (KnownBrowsers.standing(app.target, browsers)) {
            BrowserStanding.ListedWithAnotherSigner ->
                return FillDecision.Refused(FillRefusal.BrowserSignerNotListed)
            BrowserStanding.NotListed ->
                return if (found.hasWebContent) {
                    FillDecision.Refused(FillRefusal.NotARecognisedBrowser)
                } else {
                    FillDecision.Ready(app, found.username, found.password)
                }
            BrowserStanding.Recognised -> Unit
        }
        val page = found.page ?: return FillDecision.Refused(FillRefusal.UnknownWebsite)
        val scheme = page.scheme ?: return FillDecision.Refused(FillRefusal.UnknownWebsite)
        val site = origins.normalize(scheme, page.domain)
            ?: return FillDecision.Refused(FillRefusal.UnknownWebsite)
        val web = Requester(app.target.copy(webOrigin = site.origin), app.label, site)
        return FillDecision.Ready(web, found.username, found.password)
    }
}

object FillContext {
    fun evaluate(context: Context, structure: AssistStructure): FillContextResult {
        val form = AssistStructureReader.parse(structure)
        val requester = when (form) {
            is FormParseResult.Found -> RequesterResolver(context).resolve(structure)
            else -> RequesterResult.Refused(RefusalReason.NoPackage)
        }
        return when (val decision = FillRules.decide(form, requester, RustWebOriginRule)) {
            is FillDecision.Ready -> FillContextResult.Ready(decision.requester, decision.username, decision.password)
            is FillDecision.Refused -> FillContextResult.Refused(decision.refusal)
        }
    }
}
