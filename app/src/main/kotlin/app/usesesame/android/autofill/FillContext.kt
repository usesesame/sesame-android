package app.usesesame.android.autofill

import android.app.assist.AssistStructure
import android.content.Context
import android.view.autofill.AutofillId

sealed interface FillRefusal {
    data object NoPasswordField : FillRefusal
    data object TooComplex : FillRefusal
    data class UnsafeRequester(val reason: RefusalReason) : FillRefusal
}

sealed interface FillContextResult {
    class Ready(
        val requester: Requester,
        val usernameId: AutofillId?,
        val passwordId: AutofillId,
    ) : FillContextResult

    data class Refused(val refusal: FillRefusal) : FillContextResult
}

object FillContext {
    fun evaluate(context: Context, structure: AssistStructure): FillContextResult {
        val form = when (val parsed = AssistStructureReader.parse(structure)) {
            is FormParseResult.Found -> parsed
            FormParseResult.NoPasswordField ->
                return FillContextResult.Refused(FillRefusal.NoPasswordField)
            FormParseResult.TooComplex ->
                return FillContextResult.Refused(FillRefusal.TooComplex)
        }
        return when (val requester = RequesterResolver(context).resolve(structure)) {
            is RequesterResult.Refused ->
                FillContextResult.Refused(FillRefusal.UnsafeRequester(requester.reason))
            is RequesterResult.Allowed ->
                FillContextResult.Ready(requester.requester, form.username, form.password)
        }
    }
}
