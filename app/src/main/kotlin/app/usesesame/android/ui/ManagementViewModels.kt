package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.TrashEntry
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultSessionHandle

sealed interface ListContent<out T> {
    data object Loading : ListContent<Nothing>

    class Loaded<T>(val items: List<T>) : ListContent<T>

    class Failed(val kind: VaultErrorKind) : ListContent<Nothing>
}

class WriteFailure(val kind: VaultErrorKind, val reason: ValidationReason?, val key: String?) {
    val message: String
        get() = if (kind == VaultErrorKind.Validation && reason != null) {
            Copy.validationMessage(reason, key.orEmpty(), Copy.FOLDER_NAME)
        } else {
            Copy.errorMessage(kind)
        }
}

private fun failureOf(error: Throwable): WriteFailure {
    val vault = error as? VaultException
    return WriteFailure(vault?.kind ?: VaultErrorKind.Internal, vault?.reason, vault?.fieldKey)
}

abstract class SessionScopedViewModel(
    protected val sessions: SessionHolder,
    protected val scheduler: SearchScheduler,
) : ViewModel() {
    protected var generation = 0
    protected var closed = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { lockCleared() } }

    protected abstract fun clear()

    private fun lockCleared() {
        if (closed) return
        generation += 1
        clear()
    }

    protected fun <T> background(
        work: (VaultSessionHandle) -> T,
        done: (Result<T>) -> Unit,
    ) {
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession(block = work))
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                val failed = outcome.exceptionOrNull() as? VaultException
                if (failed?.kind == VaultErrorKind.Locked) return@runOnMain
                done(outcome)
            }
        }
    }

    override fun onCleared() = release()

    fun release() {
        if (closed) return
        closed = true
        removeLockListener()
        generation += 1
        clear()
        scheduler.shutdown()
    }
}

class TrashViewModel(
    sessions: SessionHolder,
    scheduler: SearchScheduler,
) : SessionScopedViewModel(sessions, scheduler) {
    var content by mutableStateOf<ListContent<TrashEntry>>(ListContent.Loading)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set
    var restoringId by mutableStateOf<String?>(null)
        private set

    fun open() {
        if (closed || content !is ListContent.Loading) return
        refresh()
    }

    private fun refresh() {
        background({ it.trash() }) { outcome ->
            content = outcome.fold(
                onSuccess = { ListContent.Loaded(it) },
                onFailure = { ListContent.Failed(failureOf(it).kind) },
            )
        }
    }

    fun restore(entry: TrashEntry) {
        if (closed || restoringId != null) return
        restoringId = entry.item.id
        failure = null
        notice = null
        background({ it.restoreItem(entry.item.id) }) { outcome ->
            restoringId = null
            outcome.fold(
                onSuccess = {
                    notice = Copy.restoredNotice(it.title)
                    refresh()
                },
                onFailure = {
                    failure = failureOf(it).kind
                    refresh()
                },
            )
        }
    }

    override fun clear() {
        content = ListContent.Loading
        notice = null
        failure = null
        restoringId = null
    }
}

class HistoryViewModel(
    sessions: SessionHolder,
    scheduler: SearchScheduler,
    private val itemId: String,
) : SessionScopedViewModel(sessions, scheduler) {
    var content by mutableStateOf<ListContent<HistoryEntry>>(ListContent.Loading)
        private set
    var confirming by mutableStateOf<HistoryEntry?>(null)
        private set
    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set
    var working by mutableStateOf(false)
        private set
    var restored by mutableStateOf(false)
        private set

    fun open() {
        if (closed || content !is ListContent.Loading) return
        background({ it.history(itemId) }) { outcome ->
            content = outcome.fold(
                onSuccess = { ListContent.Loaded(it) },
                onFailure = { ListContent.Failed(failureOf(it).kind) },
            )
        }
    }

    fun requestRestore(entry: HistoryEntry) {
        if (working) return
        failure = null
        confirming = entry
    }

    fun cancelRestore() {
        if (!working) confirming = null
    }

    fun restore() {
        val entry = confirming ?: return
        if (closed || working) return
        working = true
        background({ it.restoreVersion(itemId, entry.version) }) { outcome ->
            working = false
            outcome.fold(
                onSuccess = {
                    confirming = null
                    restored = true
                },
                onFailure = { failure = failureOf(it).kind },
            )
        }
    }

    override fun clear() {
        content = ListContent.Loading
        confirming = null
        failure = null
        working = false
        restored = false
    }
}

class FoldersViewModel(
    sessions: SessionHolder,
    scheduler: SearchScheduler,
) : SessionScopedViewModel(sessions, scheduler) {
    val newName = TextFieldState()
    val renameName = TextFieldState()

    var content by mutableStateOf<ListContent<Folder>>(ListContent.Loading)
        private set
    var renaming by mutableStateOf<Folder?>(null)
        private set
    var confirmingDelete by mutableStateOf<Folder?>(null)
        private set
    var failure by mutableStateOf<WriteFailure?>(null)
        private set
    var working by mutableStateOf(false)
        private set

    fun open() {
        if (closed || content !is ListContent.Loading) return
        refresh()
    }

    private fun refresh() {
        background({ it.folders() }) { outcome ->
            content = outcome.fold(
                onSuccess = { ListContent.Loaded(it) },
                onFailure = { ListContent.Failed(failureOf(it).kind) },
            )
        }
    }

    fun create() {
        val name = newName.text.toString()
        write({ it.createFolder(name) }) { newName.clearText() }
    }

    fun startRename(folder: Folder) {
        if (working) return
        failure = null
        renaming = folder
        renameName.setTextAndPlaceCursorAtEnd(folder.name)
    }

    fun cancelRename() {
        if (working) return
        renaming = null
        failure = null
        renameName.clearText()
    }

    fun saveRename() {
        val folder = renaming ?: return
        val name = renameName.text.toString()
        write({ it.renameFolder(folder.id, name) }) {
            renaming = null
            renameName.clearText()
        }
    }

    fun requestDelete(folder: Folder) {
        if (working) return
        failure = null
        confirmingDelete = folder
    }

    fun cancelDelete() {
        if (!working) confirmingDelete = null
    }

    fun delete() {
        val folder = confirmingDelete ?: return
        write({ it.deleteFolder(folder.id) }) { confirmingDelete = null }
    }

    private fun <T> write(work: (VaultSessionHandle) -> T, onSuccess: () -> Unit) {
        if (closed || working) return
        working = true
        failure = null
        background(work) { outcome ->
            working = false
            outcome.fold(
                onSuccess = {
                    onSuccess()
                    refresh()
                },
                onFailure = {
                    failure = failureOf(it)
                    refresh()
                },
            )
        }
    }

    override fun clear() {
        content = ListContent.Loading
        newName.clearText()
        renameName.clearText()
        renaming = null
        confirmingDelete = null
        failure = null
        working = false
    }
}

class FolderPickerViewModel(
    sessions: SessionHolder,
    scheduler: SearchScheduler,
    private val itemId: String,
) : SessionScopedViewModel(sessions, scheduler) {
    class Options(val folders: List<Folder>, val currentId: String?)

    var content by mutableStateOf<ListContent<Options>>(ListContent.Loading)
        private set
    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set
    var moved by mutableStateOf(false)
        private set

    fun open() {
        if (closed || content !is ListContent.Loading) return
        background({ Options(it.folders(), it.itemDetail(itemId).folderId) }) { outcome ->
            content = outcome.fold(
                onSuccess = { ListContent.Loaded(listOf(it)) },
                onFailure = { ListContent.Failed(failureOf(it).kind) },
            )
        }
    }

    fun pick(folderId: String?) {
        if (closed) return
        failure = null
        background({ it.setItemFolder(itemId, folderId) }) { outcome ->
            outcome.fold(
                onSuccess = { moved = true },
                onFailure = { failure = failureOf(it).kind },
            )
        }
    }

    override fun clear() {
        content = ListContent.Loading
        failure = null
        moved = false
    }
}
