package app.usesesame.android.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import app.usesesame.android.MainActivity
import app.usesesame.android.R
import app.usesesame.android.sesame
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.VaultException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SesameAutofillService : AutofillService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback,
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null || cancellationSignal.isCanceled) {
            callback.onSuccess(null)
            return
        }
        val ready = FillContext.evaluate(this, structure) as? FillContextResult.Ready
        if (ready == null || cancellationSignal.isCanceled) {
            callback.onSuccess(null)
            return
        }
        scope.launch {
            val logins = withContext(Dispatchers.Default) { loginsWhileUnlocked(ready) }
            if (cancellationSignal.isCanceled) return@launch
            callback.onSuccess(SuggestionResponse.build(this@SesameAutofillService, ready, logins, request))
        }
    }

    private fun loginsWhileUnlocked(ready: FillContextResult.Ready): List<LoginSummary>? = try {
        val requester = ready.requester
        val logins = sesame.sessions.withSession(touch = false) { it.loginsFor(requester.target, requester.label) }
        loginsToOffer(logins, fillsPassword = ready.passwordId != null)
    } catch (_: VaultException) {
        null
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

object SuggestionResponse {
    fun build(
        context: Context,
        ready: FillContextResult.Ready,
        logins: List<LoginSummary>?,
        request: FillRequest,
    ): FillResponse {
        val ids = listOfNotNull(ready.usernameId, ready.passwordId)
        val suggestions = suggestionsFor(logins)
        val onKeyboard = keyboardSuggestions(suggestions, request.inlineSuggestionsRequest?.maxSuggestionCount ?: 0)
        val response = FillResponse.Builder()
        suggestions.forEachIndexed { index, suggestion ->
            val place = onKeyboard.indexOf(suggestion)
            val inline = if (place < 0) null else inlinePresentation(context, request, suggestion, place)
            val dataset = dataset(menuPresentation(context, suggestion), inline, ids)
            dataset.setAuthentication(authenticationSender(context, index, ready.requester, suggestion))
            response.addDataset(dataset.build())
        }
        return response.build()
    }

    private fun dataset(menu: RemoteViews, inline: InlinePresentation?, ids: List<AutofillId>): Dataset.Builder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val presentations = Presentations.Builder()
                .setMenuPresentation(menu)
                .apply { inline?.let { setInlinePresentation(it) } }
                .build()
            Dataset.Builder(presentations).also { builder ->
                ids.forEach { builder.setField(it, Field.Builder().build()) }
            }
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(menu).also { builder ->
                inline?.let { builder.setInlinePresentation(it) }
                ids.forEach { builder.setValue(it, null) }
            }
        }

    private fun menuPresentation(context: Context, suggestion: Suggestion): RemoteViews {
        if (suggestion !is Suggestion.Login) {
            return RemoteViews(context.packageName, R.layout.autofill_unlock).apply {
                setTextViewText(R.id.autofill_unlock_label, title(context, suggestion))
            }
        }
        return RemoteViews(context.packageName, R.layout.autofill_login).apply {
            setTextViewText(R.id.autofill_login_title, suggestion.title)
            setTextViewText(R.id.autofill_login_username, suggestion.username)
            if (suggestion.username.isEmpty()) setViewVisibility(R.id.autofill_login_username, View.GONE)
        }
    }

    private fun title(context: Context, suggestion: Suggestion): String = when (suggestion) {
        Suggestion.Unlock -> context.getString(R.string.autofill_unlock)
        Suggestion.Open -> context.getString(R.string.autofill_open)
        Suggestion.OtherLogins -> context.getString(R.string.autofill_other_logins)
        is Suggestion.Login -> suggestion.title
    }

    private fun authenticationSender(
        context: Context,
        index: Int,
        requester: Requester,
        suggestion: Suggestion,
    ): IntentSender {
        val intent = Intent(context, FillActivity::class.java)
        return PendingIntent.getActivity(
            context,
            index,
            SuggestionIntent.write(intent, requester.target, (suggestion as? Suggestion.Login)?.id),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        ).intentSender
    }

    @SuppressLint("RestrictedApi")
    private fun inlinePresentation(
        context: Context,
        request: FillRequest,
        suggestion: Suggestion,
        place: Int,
    ): InlinePresentation? {
        val specs = request.inlineSuggestionsRequest?.inlinePresentationSpecs.orEmpty()
        val spec = specs.getOrNull(place) ?: specs.lastOrNull() ?: return null
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        val attribution = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val title = title(context, suggestion)
        val username = (suggestion as? Suggestion.Login)?.username.orEmpty()
        val content = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(title)
            .setContentDescription(if (username.isEmpty()) title else "$title, $username")
        if (username.isNotEmpty()) content.setSubtitle(username)
        return InlinePresentation(content.build().slice, spec, false)
    }
}
