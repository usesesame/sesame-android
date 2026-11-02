package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.sesame
import app.usesesame.android.vault.ItemSummary

@Composable
fun ItemEditorRoute(model: ItemEditorViewModel, onDone: () -> Unit) {
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.finished) { if (model.finished != null) onDone() }
    ItemEditorScreen(model)
}

@Composable
fun TrashRoute(onBack: () -> Unit, onSelect: (Destination) -> Unit) {
    val sessions = LocalContext.current.sesame.sessions
    val model = remember { TrashViewModel(sessions, HandlerSearchScheduler()) }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    BackHandler(onBack = onBack)
    MainFrame(destination = Destination.Settings, onSelect = onSelect) {
        TrashScreen(
            content = model.content,
            notice = model.notice,
            failure = model.failure,
            restoringId = model.restoringId,
            onRestore = model::restore,
            onBack = onBack,
        )
    }
}

@Composable
fun FoldersRoute(onBack: () -> Unit, onSelect: (Destination) -> Unit) {
    val sessions = LocalContext.current.sesame.sessions
    val model = remember { FoldersViewModel(sessions, HandlerSearchScheduler()) }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    val deleting = model.confirmingDelete
    BackHandler { if (deleting != null) model.cancelDelete() else onBack() }
    if (deleting != null) {
        ConfirmFrame(
            title = Copy.folderDeleteTitle(deleting.name),
            body = Copy.FOLDER_DELETE_BODY,
            error = model.failure?.message,
        ) {
            PrimaryButton(Copy.DELETE, model::delete, enabled = !model.working)
            SecondaryButton(Copy.CANCEL, model::cancelDelete, enabled = !model.working)
        }
        return
    }
    MainFrame(destination = Destination.Settings, onSelect = onSelect) {
        FoldersScreen(
            content = model.content,
            newName = model.newName,
            renameName = model.renameName,
            renaming = model.renaming,
            failure = model.failure,
            working = model.working,
            onCreate = model::create,
            onStartRename = model::startRename,
            onSaveRename = model::saveRename,
            onCancelRename = model::cancelRename,
            onDelete = model::requestDelete,
            onBack = onBack,
        )
    }
}

@Composable
fun HistoryRoute(item: ItemSummary, onBack: () -> Unit, onSelect: (Destination) -> Unit) {
    val sessions = LocalContext.current.sesame.sessions
    val model = remember(item.id) { HistoryViewModel(sessions, HandlerSearchScheduler(), item.id) }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.restored) { if (model.restored) onBack() }
    val confirming = model.confirming
    BackHandler { if (confirming != null) model.cancelRestore() else onBack() }
    if (confirming != null) {
        ConfirmFrame(
            title = Copy.RESTORE_VERSION_TITLE,
            body = Copy.RESTORE_VERSION_BODY,
            error = model.failure?.let(Copy::errorMessage),
        ) {
            PrimaryButton(Copy.RESTORE_VERSION, model::restore, enabled = !model.working)
            SecondaryButton(Copy.CANCEL, model::cancelRestore, enabled = !model.working)
        }
        return
    }
    MainFrame(destination = Destination.Vault, onSelect = onSelect) {
        HistoryScreen(
            itemTitle = item.title,
            content = model.content,
            failure = model.failure,
            onRestore = model::requestRestore,
            onBack = onBack,
        )
    }
}

@Composable
fun FolderPickerRoute(item: ItemSummary, onBack: () -> Unit) {
    val sessions = LocalContext.current.sesame.sessions
    val model = remember(item.id) { FolderPickerViewModel(sessions, HandlerSearchScheduler(), item.id) }
    DisposableEffect(model) { onDispose { model.release() } }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.moved) { if (model.moved) onBack() }
    BackHandler(onBack = onBack)
    val options = (model.content as? ListContent.Loaded)?.items?.firstOrNull()
    FolderChoiceScreen(
        title = Copy.MOVE_TO_FOLDER,
        folders = options?.folders.orEmpty(),
        currentId = options?.currentId,
        onPick = model::pick,
        onClose = onBack,
        error = model.failure?.let(Copy::errorMessage),
    )
}
