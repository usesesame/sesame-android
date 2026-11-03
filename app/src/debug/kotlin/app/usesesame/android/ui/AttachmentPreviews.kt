package app.usesesame.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind

@Preview(name = "Attachments light", widthDp = 360)
@Preview(name = "Attachments dark", widthDp = 360, uiMode = 32)
@Composable
fun AttachmentListPreview() {
    AttachmentPreview(AttachmentPreviewMode.List)
}

@Preview(name = "Attachment error", widthDp = 360)
@Composable
fun AttachmentErrorPreview() {
    AttachmentPreview(AttachmentPreviewMode.Failure)
}

@Preview(name = "Attachment presence", widthDp = 360)
@Composable
fun AttachmentPresencePreview() {
    AttachmentPreview(AttachmentPreviewMode.Presence)
}

private enum class AttachmentPreviewMode {
    List,
    Failure,
    Presence,
    TooLarge,
    StorageFailed,
    RequiredAttachment,
    RequiredFilename,
}

@Composable
private fun AttachmentPreview(
    mode: AttachmentPreviewMode,
    dark: Boolean = isSystemInDarkTheme(),
    fontScale: Float = LocalDensity.current.fontScale,
) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        SesameTheme(dark = dark) {
            if (mode == AttachmentPreviewMode.Presence) {
                PasswordScreen(
                    title = Copy.PRESENCE_TITLE, body = Copy.presenceBody("example.txt"),
                    actionLabel = Copy.PRESENCE_CONFIRM, password = rememberPasswordInput(), error = null,
                    busy = false, onAction = {}, secondaryLabel = Copy.CANCEL, onSecondary = {},
                )
            } else {
                AttachmentListScreen(
                    attachments = if (mode == AttachmentPreviewMode.List) listOf(DocumentAttachment("fictional", "example.txt", "text/plain", 128uL)) else emptyList(),
                    error = attachmentProblem(mode),
                    busy = false, onBack = {}, onRefresh = {}, onSave = {}, onRemove = {}, onAdd = {},
                )
            }
        }
    }
}

private fun attachmentProblem(mode: AttachmentPreviewMode): AttachmentProblem? = when (mode) {
    AttachmentPreviewMode.Failure -> AttachmentProblem(VaultErrorKind.RevisionConflict)
    AttachmentPreviewMode.TooLarge -> AttachmentProblem(VaultErrorKind.TooLarge)
    AttachmentPreviewMode.StorageFailed -> AttachmentProblem(VaultErrorKind.StorageFailed)
    AttachmentPreviewMode.RequiredAttachment -> AttachmentProblem(VaultErrorKind.Validation, ValidationReason.Required, "attachment")
    AttachmentPreviewMode.RequiredFilename -> AttachmentProblem(VaultErrorKind.Validation, ValidationReason.Required, "filename")
    else -> null
}

@Preview
@Composable
fun AttachmentListLight() = AttachmentPreview(AttachmentPreviewMode.List, false, 1f)

@Preview
@Composable
fun AttachmentListDark() = AttachmentPreview(AttachmentPreviewMode.List, true, 1f)

@Preview
@Composable
fun AttachmentListLarge() = AttachmentPreview(AttachmentPreviewMode.List, false, 2f)

@Preview
@Composable
fun AttachmentErrorLight() = AttachmentPreview(AttachmentPreviewMode.Failure, false, 1f)

@Preview
@Composable
fun AttachmentErrorDark() = AttachmentPreview(AttachmentPreviewMode.Failure, true, 1f)

@Preview
@Composable
fun AttachmentErrorLarge() = AttachmentPreview(AttachmentPreviewMode.Failure, false, 2f)

@Preview
@Composable
fun AttachmentTooLargeLight() = AttachmentPreview(AttachmentPreviewMode.TooLarge, false, 1f)

@Preview
@Composable
fun AttachmentTooLargeDark() = AttachmentPreview(AttachmentPreviewMode.TooLarge, true, 1f)

@Preview
@Composable
fun AttachmentTooLargeLarge() = AttachmentPreview(AttachmentPreviewMode.TooLarge, false, 2f)

@Preview
@Composable
fun AttachmentStorageFailedLight() = AttachmentPreview(AttachmentPreviewMode.StorageFailed, false, 1f)

@Preview
@Composable
fun AttachmentStorageFailedDark() = AttachmentPreview(AttachmentPreviewMode.StorageFailed, true, 1f)

@Preview
@Composable
fun AttachmentStorageFailedLarge() = AttachmentPreview(AttachmentPreviewMode.StorageFailed, false, 2f)

@Preview
@Composable
fun AttachmentEmptyLight() = AttachmentPreview(AttachmentPreviewMode.RequiredAttachment, false, 1f)

@Preview
@Composable
fun AttachmentEmptyDark() = AttachmentPreview(AttachmentPreviewMode.RequiredAttachment, true, 1f)

@Preview
@Composable
fun AttachmentEmptyLarge() = AttachmentPreview(AttachmentPreviewMode.RequiredAttachment, false, 2f)

@Preview
@Composable
fun AttachmentNameMissingLight() = AttachmentPreview(AttachmentPreviewMode.RequiredFilename, false, 1f)

@Preview
@Composable
fun AttachmentNameMissingDark() = AttachmentPreview(AttachmentPreviewMode.RequiredFilename, true, 1f)

@Preview
@Composable
fun AttachmentNameMissingLarge() = AttachmentPreview(AttachmentPreviewMode.RequiredFilename, false, 2f)

@Preview
@Composable
fun AttachmentPresenceLight() = AttachmentPreview(AttachmentPreviewMode.Presence, false, 1f)

@Preview
@Composable
fun AttachmentPresenceDark() = AttachmentPreview(AttachmentPreviewMode.Presence, true, 1f)

@Preview
@Composable
fun AttachmentPresenceLarge() = AttachmentPreview(AttachmentPreviewMode.Presence, false, 2f)
