package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.sesame
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.displayNameOf
import kotlinx.coroutines.launch

@Composable
fun AttachmentRoute(detail: ItemDetail, onBack: () -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val model = remember(detail.id) { AttachmentViewModel(context.sesame.sessions, HandlerSearchScheduler(), detail.id, detail.revision) }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.load() }
    var deleting by remember { mutableStateOf<DocumentAttachment?>(null) }
    var inputEpoch by remember { mutableStateOf<Long?>(null) }
    val password = rememberPasswordInput()
    val input = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val expected = inputEpoch
        inputEpoch = null
        if (uri != null && expected != null && expected == context.sesame.sessions.currentEpoch()) {
            val name = displayNameOf(resolver, uri).ifBlank { "Attachment" }
            val type = runCatching { resolver.getType(uri) }.getOrNull().orEmpty()
            model.add(name, type) {
                val stream = resolver.openInputStream(uri) ?: throw VaultException(VaultErrorKind.StorageFailed)
                stream.use { readAttachment(it) }
            }
        }
    }
    val output = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri == null) model.cancelExport() else model.save { resolver.openOutputStream(uri, "wt") }
    }
    val selected = model.export
    LaunchedEffect(selected) { if (selected != null) output.launch("sesame-attachment") }
    BackHandler {
        when {
            model.prompt != null -> model.cancelPrompt()
            deleting != null -> deleting = null
            else -> onBack()
        }
    }
    val prompt = model.prompt
    if (prompt != null) {
        PasswordScreen(
            title = Copy.PRESENCE_TITLE,
            body = Copy.presenceBody(prompt.filename),
            actionLabel = Copy.PRESENCE_CONFIRM,
            password = password,
            error = model.problem?.let(AttachmentCopy::message),
            busy = model.busy,
            onAction = { if (!model.busy && !password.isEmpty) model.grant(password.consume()) },
            secondaryLabel = null,
            onSecondary = model::cancelPrompt,
            onBack = if (model.busy) null else model::cancelPrompt,
        )
        return
    }
    val remove = deleting
    if (remove != null) {
        ConfirmFrame(title = "Remove attachment?", body = "Remove ${remove.filename}?", error = model.problem?.let(AttachmentCopy::message)) {
            DangerButton(Copy.REMOVE, { model.remove(remove); deleting = null }, enabled = !model.busy)
            SecondaryButton(Copy.CANCEL, { deleting = null }, enabled = !model.busy)
        }
        return
    }
    AttachmentListScreen(
        attachments = model.attachments,
        error = model.problem,
        busy = model.busy,
        onBack = onBack,
        onRefresh = model::refresh,
        onSave = model::requestExport,
        onRemove = { deleting = it },
        onAdd = { inputEpoch = context.sesame.sessions.currentEpoch(); input.launch(arrayOf("*/*")) },
    )
}

@Composable
internal fun AttachmentListScreen(
    attachments: List<DocumentAttachment>,
    error: AttachmentProblem?,
    busy: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSave: (DocumentAttachment) -> Unit,
    onRemove: (DocumentAttachment) -> Unit,
    onAdd: () -> Unit,
) {
    PageScreen(
        header = { PageHeader(AttachmentCopy.TITLE, onBack = onBack) },
        bottom = {
            PrimaryButton("Add attachment", onAdd, enabled = !busy && attachments.size < 5)
        },
    ) {
        MetaText(AttachmentCopy.LIMITS)
        if (attachments.size >= 5) {
            MetaText(AttachmentCopy.LIMIT_REACHED, Modifier.padding(top = Spacing.s1))
        }
        ErrorText(error?.let(AttachmentCopy::message), Modifier.padding(top = Spacing.s2))
        if (error?.kind == VaultErrorKind.RevisionConflict) TextAction("Refresh", onRefresh, Modifier.offset(x = -Spacing.s3), enabled = !busy)
        Spacer(Modifier.height(Spacing.s4))
        if (attachments.isEmpty()) {
            MetaText(AttachmentCopy.EMPTY_LIST, Modifier.padding(vertical = Spacing.s4))
        }
        attachments.forEach { attachment ->
            Column {
                BodyText(attachment.filename)
                MetaText(AttachmentCopy.sizeLabel(attachment.sizeBytes))
                TextAction(AttachmentCopy.SAVE_FILE, { onSave(attachment) }, Modifier.offset(x = -Spacing.s3), enabled = !busy)
                TextAction(Copy.REMOVE, { onRemove(attachment) }, Modifier.offset(x = -Spacing.s3), enabled = !busy, destructive = true)
                HorizontalDivider(color = SesameTheme.colors.borderSoft)
            }
        }
        Spacer(Modifier.height(Spacing.s3))
    }
}
