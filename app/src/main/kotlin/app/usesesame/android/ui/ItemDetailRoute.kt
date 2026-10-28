package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.sesame
import app.usesesame.android.vault.ItemSummary

@Composable
fun ItemDetailRoute(
    item: ItemSummary,
    onBack: () -> Unit,
    onSelect: (Destination) -> Unit,
) {
    val app = LocalContext.current.sesame
    val model = remember(item.id) {
        ItemDetailViewModel(app.sessions, HandlerSearchScheduler(), app.clipboard, item.id, item.kind)
    }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    LifecycleStartEffect(model) {
        model.onShown()
        onStopOrDispose { model.onLeft() }
    }
    val password = rememberPasswordInput()
    val prompt = model.prompt
    BackHandler { if (prompt != null) model.dismissPrompt() else onBack() }
    if (prompt != null) {
        PasswordScreen(
            title = Copy.PRESENCE_TITLE,
            body = Copy.presenceBody(prompt.label),
            actionLabel = Copy.PRESENCE_CONFIRM,
            password = password,
            error = prompt.error?.let(Copy::errorMessage),
            busy = prompt.busy,
            onAction = { if (!prompt.busy && !password.isEmpty) model.submitPresence(password.consume()) },
            secondaryLabel = Copy.CANCEL,
            onSecondary = model::dismissPrompt,
        )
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
            ),
            actions = DetailActions(
                onBack = onBack,
                onReveal = { model.reveal(it.key, it.label) },
                onHide = { model.hide(it.key) },
                onCopySecret = { model.copy(it.key, it.label) },
                onCopyText = model::copyText,
                onCopyCode = model::copyCode,
            ),
        )
    }
}
