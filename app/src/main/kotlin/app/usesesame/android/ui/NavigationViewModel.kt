package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

sealed interface Screen {
    class Detail(val item: ItemSummary) : Screen

    data object KindChooser : Screen

    class Editor(val model: ItemEditorViewModel) : Screen

    class History(val item: ItemSummary) : Screen

    class FolderPicker(val item: ItemSummary) : Screen

    data object Trash : Screen

    data object Folders : Screen
}

class NavigationViewModel(
    sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val newEditor: (ItemKind, String?) -> ItemEditorViewModel,
) : ViewModel() {
    var stack by mutableStateOf<List<Screen>>(emptyList())
        private set

    val current: Screen? get() = stack.lastOrNull()

    private var closed = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset() } }

    fun openItem(item: ItemSummary) = push(Screen.Detail(item))

    fun chooseKind() = push(Screen.KindChooser)

    fun startNew(kind: ItemKind) {
        val chooser = stack.lastOrNull() as? Screen.KindChooser
        val base = if (chooser != null) stack.dropLast(1) else stack
        stack = base + Screen.Editor(newEditor(kind, null))
    }

    fun edit(item: ItemSummary) = push(Screen.Editor(newEditor(item.kind, item.id)))

    fun openHistory(item: ItemSummary) = push(Screen.History(item))

    fun pickFolder(item: ItemSummary) = push(Screen.FolderPicker(item))

    fun openTrash() = push(Screen.Trash)

    fun openFolders() = push(Screen.Folders)

    fun back() {
        val top = stack.lastOrNull() ?: return
        stack = stack.dropLast(1)
        releaseScreen(top)
    }

    fun reset() {
        val dropped = stack
        stack = emptyList()
        dropped.forEach(::releaseScreen)
    }

    private fun push(screen: Screen) {
        if (closed) {
            releaseScreen(screen)
            return
        }
        stack = stack + screen
    }

    private fun releaseScreen(screen: Screen) {
        if (screen is Screen.Editor) screen.model.release()
    }

    override fun onCleared() {
        closed = true
        removeLockListener()
        reset()
        scheduler.shutdown()
    }
}
