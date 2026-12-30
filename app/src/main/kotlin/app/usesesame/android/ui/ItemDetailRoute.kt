package app.usesesame.android.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.sesame
import app.usesesame.android.vault.ItemSummary

@Composable
fun PresenceScreen(
    prompt: PresencePrompt,
    password: PasswordInput,
    onSubmit: (ByteArray) -> Unit,
    onDismiss: () -> Unit,
) {
    PasswordScreen(
        title = Copy.PRESENCE_TITLE,
        body = Copy.presenceBody(prompt.label),
        actionLabel = Copy.PRESENCE_CONFIRM,
        password = password,
        error = prompt.error?.let(Copy::errorMessage),
        busy = prompt.busy,
        onAction = { if (!prompt.busy && !password.isEmpty) onSubmit(password.consume()) },
        secondaryLabel = null,
        onSecondary = onDismiss,
        onBack = if (prompt.busy) null else onDismiss,
    )
}

@Composable
fun ItemDetailRoute(
    item: ItemSummary,
    onBack: () -> Unit,
    onSelect: (Destination) -> Unit,
    onEdit: () -> Unit,
    onHistory: () -> Unit,
    onMove: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.sesame
    val model = remember(item.id) {
        ItemDetailViewModel(app.sessions, HandlerSearchScheduler(), app.clipboard, item.id, item.kind)
    }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    LifecycleStartEffect(model) {
        model.onShown()
        onStopOrDispose { model.onLeft() }
    }
    var showingAttachments by remember(item.id) { mutableStateOf(false) }
    var websiteError by remember(item.id) { mutableStateOf<String?>(null) }
    val password = rememberPasswordInput()
    val prompt = model.prompt
    val openWebsite: (String) -> Unit = { url ->
        if (isHttpWebsite(url)) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                websiteError = null
            } catch (_: ActivityNotFoundException) {
                websiteError = Copy.OPEN_WEBSITE_FAILED
            }
        }
    }
    LaunchedEffect(model.deleted) { if (model.deleted) onBack() }
    BackHandler {
        when {
            showingAttachments -> { showingAttachments = false; model.refresh() }
            prompt != null -> model.dismissPrompt()
            model.confirmingDelete -> model.cancelDelete()
            else -> onBack()
        }
    }
    val loaded = (model.content as? DetailContent.Loaded)?.detail
    if (showingAttachments && loaded != null) {
        AttachmentRoute(loaded) { showingAttachments = false; model.refresh() }
        return
    }
    if (model.confirmingDelete && loaded != null) {
        ConfirmFrame(
            title = Copy.deleteTitle(loaded.title),
            body = Copy.DELETE_BODY,
            error = model.failure?.let(Copy::errorMessage),
        ) {
            DangerButton(Copy.DELETE, model::delete, enabled = !model.working)
            SecondaryButton(Copy.CANCEL, model::cancelDelete, enabled = !model.working)
        }
        return
    }
    if (prompt != null) {
        PresenceScreen(prompt, password, model::submitPresence, model::dismissPrompt)
        return
    }
    MainFrame(destination = Destination.Vault, onSelect = onSelect) {
        ItemDetailScreen(
            ui = DetailUi(
                content = model.content,
                revealed = model.revealed.mapNotNull { (key, value) -> value.text?.let { key to it } }.toMap(),
                code = model.code,
                codeUnavailable = model.codeUnavailable,
                notice = model.notice,
                failure = model.failure,
                tagInput = model.tagInput,
                tagError = model.tagError,
                working = model.working,
                websiteError = websiteError,
            ),
            actions = DetailActions(
                onBack = onBack,
                onReveal = { model.reveal(it.key, it.label) },
                onHide = { model.hide(it.key) },
                onCopySecret = { model.copy(it.key, it.label) },
                onCopyText = model::copyText,
                onCopyCode = model::copyCode,
                onEdit = onEdit,
                onToggleFavourite = model::toggleFavourite,
                onMove = onMove,
                onHistory = onHistory,
                onAttachments = { showingAttachments = true },
                onAddTag = model::addTag,
                onRemoveTag = model::removeTag,
                onOpenWebsite = openWebsite,
                onDelete = model::requestDelete,
            ),
        )
    }
}
