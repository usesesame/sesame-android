package app.usesesame.android.ui

import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.util.Locale

data class AttachmentProblem(
    val kind: VaultErrorKind,
    val reason: ValidationReason? = null,
    val fieldKey: String? = null,
)

fun attachmentProblem(error: Throwable, fallback: VaultErrorKind = VaultErrorKind.Internal): AttachmentProblem {
    val failure = error as? VaultException
    return AttachmentProblem(
        kind = failure?.kind ?: fallback,
        reason = failure?.reason,
        fieldKey = failure?.fieldKey,
    )
}

object AttachmentCopy {
    const val TITLE = "Attachments"
    const val SAVE_FILE = "Save file"
    const val EMPTY_LIST = "This document has no attachments."
    const val LIMITS = "Up to 5 files, 5 MiB each."
    const val LIMIT_REACHED =
        "This document has 5 attachments, which is the limit. Remove one before adding another."
    const val TOO_LARGE = "That file is larger than 5 MiB, so Sesame did not add it."
    const val IO_FAILED = "Sesame could not read or save the attachment file. Try again."
    const val EMPTY = "That file is empty, so Sesame did not add it."
    const val TOO_MANY = "A document can hold up to 5 attachments."
    const val NAME_MISSING = "That file has no name. Rename the file and choose it again."
    const val NAME_TOO_LONG = "That file name is too long. Rename the file and choose it again."
    const val NAME_INVALID = "That file name cannot be used. Rename the file and choose it again."
    const val TYPE_INVALID = "Sesame cannot use that file type."
    const val REFUSED = "Sesame cannot add that file."

    fun sizeLabel(sizeBytes: ULong): String {
        val megabytes = sizeBytes.toDouble() / (1024 * 1024)
        if (megabytes >= 1) return formatSize(megabytes, "MB")
        return formatSize(sizeBytes.toDouble() / 1024, "KB")
    }

    private fun formatSize(value: Double, unit: String): String {
        val rounded = Math.round(value * 10) / 10.0
        val shown = when {
            rounded >= 10 -> Math.round(rounded).toString()
            rounded % 1.0 == 0.0 -> rounded.toInt().toString()
            else -> String.format(Locale.US, "%.1f", rounded)
        }
        return "$shown $unit"
    }

    fun message(problem: AttachmentProblem): String = when (problem.kind) {
        VaultErrorKind.TooLarge -> TOO_LARGE
        VaultErrorKind.StorageFailed -> IO_FAILED
        VaultErrorKind.Validation -> validationMessage(problem)
        else -> Copy.errorMessage(problem.kind)
    }

    private fun validationMessage(problem: AttachmentProblem): String {
        if (problem.reason == ValidationReason.VaultFull) {
            return Copy.validationMessage(problem.reason, problem.fieldKey.orEmpty(), "")
        }
        return when (problem.fieldKey) {
            "attachment" -> when (problem.reason) {
                ValidationReason.Required -> EMPTY
                ValidationReason.TooLong -> TOO_LARGE
                else -> REFUSED
            }
            "filename" -> when (problem.reason) {
                ValidationReason.Required -> NAME_MISSING
                ValidationReason.TooLong -> NAME_TOO_LONG
                else -> NAME_INVALID
            }
            "contentType" -> TYPE_INVALID
            "attachments" -> TOO_MANY
            else -> REFUSED
        }
    }
}
