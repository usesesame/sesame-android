package app.usesesame.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.VaultErrorKind

@Preview(name = "Attachments light", widthDp = 360)
@Preview(name = "Attachments dark", widthDp = 360, uiMode = 32)
@Composable
fun AttachmentListPreview() {
    SesameTheme {
        AttachmentListScreen(
            attachments = listOf(DocumentAttachment("fictional", "example.txt", "text/plain", 128uL)),
            error = null, busy = false, onBack = {}, onRefresh = {}, onSave = {}, onRemove = {}, onAdd = {},
        )
    }
}

@Preview(name = "Attachment error", widthDp = 360)
@Composable
fun AttachmentErrorPreview() {
    SesameTheme {
        AttachmentListScreen(
            attachments = emptyList(), error = VaultErrorKind.RevisionConflict, busy = false,
            onBack = {}, onRefresh = {}, onSave = {}, onRemove = {}, onAdd = {},
        )
    }
}

@Preview(name = "Attachment presence", widthDp = 360)
@Composable
fun AttachmentPresencePreview() {
    SesameTheme {
        PasswordScreen(
            title = Copy.PRESENCE_TITLE, body = Copy.presenceBody("example.txt"),
            actionLabel = Copy.PRESENCE_CONFIRM, password = rememberPasswordInput(), error = null,
            busy = false, onAction = {}, secondaryLabel = Copy.CANCEL, onSecondary = {},
        )
    }
}
