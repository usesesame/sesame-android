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
import android.view.autofill.AutofillId
import android.widget.RemoteViews
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import app.usesesame.android.MainActivity
import app.usesesame.android.R

class SesameAutofillService : AutofillService() {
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
        val ids = listOfNotNull(ready.usernameId, ready.passwordId)
        val response = UnlockResponse.build(this, ids, request)
        if (cancellationSignal.isCanceled) return
        callback.onSuccess(response)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }
}

object UnlockResponse {
    fun build(
        context: Context,
        ids: List<AutofillId>,
        request: FillRequest,
    ): FillResponse {
        val sender = authenticationSender(context)
        val menu = RemoteViews(context.packageName, R.layout.autofill_unlock)
        val inline = inlinePresentation(context, request)
        val dataset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
        dataset.setAuthentication(sender)
        return FillResponse.Builder().addDataset(dataset.build()).build()
    }

    private fun authenticationSender(context: Context): IntentSender =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, FillActivity::class.java),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
        ).intentSender

    @SuppressLint("RestrictedApi")
    private fun inlinePresentation(context: Context, request: FillRequest): InlinePresentation? {
        val inlineRequest = request.inlineSuggestionsRequest ?: return null
        if (!allowsInlineSuggestions(inlineRequest.maxSuggestionCount)) return null
        val spec = inlineRequest.inlinePresentationSpecs.firstOrNull() ?: return null
        if (!UiVersions.getVersions(spec.style).contains(UiVersions.INLINE_UI_VERSION_1)) return null
        val attribution = PendingIntent.getActivity(
            context,
            1,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val label = context.getString(R.string.autofill_unlock)
        val slice = InlineSuggestionUi.newContentBuilder(attribution)
            .setTitle(label)
            .setContentDescription(label)
            .build()
            .slice
        return InlinePresentation(slice, spec, false)
    }
}

fun allowsInlineSuggestions(maxSuggestionCount: Int): Boolean = maxSuggestionCount >= 1
