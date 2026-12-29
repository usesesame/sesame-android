package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

const val SEARCH_DEBOUNCE_MS: Long = 150
const val SEARCH_LIMIT: Int = 200
const val MAX_QUERY_LENGTH: Int = 256

enum class VaultShelf { Favourites, Recent }

sealed interface VaultContent {
    data object Loading : VaultContent

    class Home(
        val favourites: List<ItemSummary>,
        val allItems: List<ItemSummary>,
    ) : VaultContent

    class Items(val items: List<ItemSummary>, val fromSearch: Boolean) : VaultContent

    class Failed(val kind: VaultErrorKind) : VaultContent
}

class VaultViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    val query = TextFieldState()

    var kind by mutableStateOf<ItemKind?>(null)
        private set
    var shelf by mutableStateOf<VaultShelf?>(null)
        private set
    var content by mutableStateOf<VaultContent>(VaultContent.Loading)
        private set

    @Volatile
    private var generation = 0
    private var cancelPending: (() -> Unit)? = null
    private var closed = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { clear() } }

    fun open() {
        if (content is VaultContent.Loading) request()
    }

    fun refresh() {
        if (content !is VaultContent.Loading) request()
    }

    fun queryEdited() {
        if (query.text.isBlank()) {
            request()
            return
        }
        cancelPendingRequest()
        generation += 1
        cancelPending = scheduler.postDelayed(SEARCH_DEBOUNCE_MS) {
            cancelPending = null
            request()
        }
    }

    fun selectKind(selected: ItemKind?) {
        if (kind == selected && shelf == null) return
        kind = selected
        shelf = null
        request()
    }

    fun selectShelf(selected: VaultShelf) {
        if (shelf == selected) return
        shelf = selected
        kind = null
        request()
    }

    fun back(): Boolean {
        if (query.text.isNotEmpty()) {
            query.clearText()
            request()
            return true
        }
        if (kind != null || shelf != null) {
            kind = null
            shelf = null
            request()
            return true
        }
        return false
    }

    private fun request() {
        if (closed) return
        cancelPendingRequest()
        val id = ++generation
        val text = query.text.toString().trim()
        val selected = kind
        val from = shelf
        scheduler.runInBackground { load(id, text, selected, from) }
    }

    private fun load(id: Int, text: String, selected: ItemKind?, from: VaultShelf?) {
        if (id != generation) return
        val loaded = try {
            sessions.withSession { session ->
                when {
                    from != null -> {
                        val shelved = session.home().let { if (from == VaultShelf.Favourites) it.favourites else it.recent }
                        if (text.isEmpty()) {
                            VaultContent.Items(shelved, false)
                        } else {
                            val found = session.search(text, null, SEARCH_LIMIT).mapTo(mutableSetOf()) { it.id }
                            VaultContent.Items(shelved.filter { it.id in found }, true)
                        }
                    }
                    text.isNotEmpty() -> VaultContent.Items(session.search(text, selected, SEARCH_LIMIT), true)
                    selected != null -> VaultContent.Items(session.items(selected), false)
                    else -> VaultContent.Home(session.home().favourites, session.items(null))
                }
            }
        } catch (failure: VaultException) {
            when (failure.kind) {
                VaultErrorKind.Locked -> return
                VaultErrorKind.InvalidInput -> VaultContent.Items(emptyList(), true)
                else -> VaultContent.Failed(failure.kind)
            }
        }
        scheduler.runOnMain {
            if (id == generation && !closed) content = loaded
        }
    }

    private fun cancelPendingRequest() {
        cancelPending?.invoke()
        cancelPending = null
    }

    private fun clear() {
        cancelPendingRequest()
        generation += 1
        query.clearText()
        kind = null
        shelf = null
        content = VaultContent.Loading
    }

    override fun onCleared() = release()

    fun release() {
        closed = true
        removeLockListener()
        clear()
        scheduler.shutdown()
    }
}
