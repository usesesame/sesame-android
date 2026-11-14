package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.CodeSummary
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

class CodeRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val current: CurrentCode?,
)

const val CODES_FILTER_AFTER: Int = 5

fun filterCodeRows(rows: List<CodeRow>, query: String): List<CodeRow> {
    val text = query.trim()
    if (text.isEmpty()) return rows
    return rows.filter {
        it.title.contains(text, ignoreCase = true) || it.subtitle.contains(text, ignoreCase = true)
    }
}

sealed interface CodesContent {
    data object Loading : CodesContent

    class Loaded(val rows: List<CodeRow>) : CodesContent

    class Failed(val kind: VaultErrorKind) : CodesContent
}

class CodesViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val clipboard: SensitiveClipboard,
) : ViewModel() {
    var content by mutableStateOf<CodesContent>(CodesContent.Loading)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private var generation = 0
    private var closed = false
    private var shown = false
    private var listed: List<CodeSummary>? = null
    private var cancelTick: (() -> Unit)? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { clear() } }

    fun onShown() {
        if (closed || shown) return
        shown = true
        refresh()
        scheduleTick()
    }

    fun onLeft() {
        shown = false
        cancelTick?.invoke()
        cancelTick = null
        clear()
    }

    fun copy(row: CodeRow) {
        val current = row.current ?: return
        clipboard.copy(current.code)
        notice = Copy.copied(Copy.VERIFICATION_CODE)
    }

    private fun scheduleTick() {
        cancelTick = scheduler.postDelayed(CODE_REFRESH_MS) {
            cancelTick = null
            if (shown && !closed) {
                refresh()
                scheduleTick()
            }
        }
    }

    private fun refresh() {
        val expected = generation
        val known = listed
        scheduler.runInBackground {
            val outcome = try {
                sessions.withSession(touch = false) { session ->
                    val summaries = known ?: session.codes()
                    summaries to summaries.map { summary ->
                        val current = try {
                            session.currentCode(summary.id)
                        } catch (error: VaultException) {
                            if (error.kind == VaultErrorKind.Locked) throw error
                            null
                        }
                        CodeRow(summary.id, summary.title, summary.subtitle, current)
                    }
                }
            } catch (error: VaultException) {
                if (error.kind == VaultErrorKind.Locked) return@runInBackground
                scheduler.runOnMain {
                    if (expected == generation && !closed) content = CodesContent.Failed(error.kind)
                }
                return@runInBackground
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                listed = outcome.first
                content = CodesContent.Loaded(outcome.second)
            }
        }
    }

    private fun clear() {
        generation += 1
        listed = null
        notice = null
        content = CodesContent.Loading
    }

    override fun onCleared() = release()

    fun release() {
        closed = true
        shown = false
        cancelTick?.invoke()
        cancelTick = null
        removeLockListener()
        clear()
        scheduler.shutdown()
    }
}
