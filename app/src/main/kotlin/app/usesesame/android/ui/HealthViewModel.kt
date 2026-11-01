package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.HealthReport
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

sealed interface HealthContent {
    data object Loading : HealthContent

    class Loaded(val report: HealthReport, val layout: HealthLayout) : HealthContent

    class Failed(val kind: VaultErrorKind) : HealthContent
}

class HealthRowGroup(val heading: String?, val items: List<HealthItem>)

class HealthSection(val kind: FindingKind, val count: Int, val groups: List<HealthRowGroup>)

class HealthLayout(val sections: List<HealthSection>, val clear: List<FindingKind>)

fun healthLayout(report: HealthReport): HealthLayout {
    val sections = mutableListOf<HealthSection>()
    val clear = mutableListOf<FindingKind>()
    for (category in report.categories) {
        if (category.count == 0 || category.items.isEmpty()) {
            clear.add(category.kind)
            continue
        }
        val groups = if (category.kind == FindingKind.Reused && report.reuseGroups.isNotEmpty()) {
            reusedGroups(category.items, report)
        } else {
            listOf(HealthRowGroup(null, category.items))
        }
        sections.add(HealthSection(category.kind, category.count, groups))
    }
    return HealthLayout(sections, clear)
}

private fun reusedGroups(items: List<HealthItem>, report: HealthReport): List<HealthRowGroup> {
    val byId = items.associateBy { it.id }
    val placed = mutableSetOf<String>()
    val groups = mutableListOf<HealthRowGroup>()
    for (group in report.reuseGroups.sortedBy { it.group }) {
        val members = group.itemIds.mapNotNull { byId[it] }
        if (members.isEmpty()) continue
        placed.addAll(members.map { it.id })
        groups.add(HealthRowGroup(HealthCopy.sameOn(members.size), members))
    }
    val rest = items.filter { it.id !in placed }
    if (rest.isNotEmpty()) groups.add(HealthRowGroup(null, rest))
    return groups
}

class HealthViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    var content by mutableStateOf<HealthContent>(HealthContent.Loading)
        private set

    private var generation = 0
    private var closed = false
    private var shown = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { clear() } }

    fun onShown() {
        if (closed || shown) return
        shown = true
        load()
    }

    fun onLeft() {
        shown = false
        clear()
    }

    private fun load() {
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                sessions.withSession { it.health() }
            } catch (error: VaultException) {
                if (error.kind == VaultErrorKind.Locked) return@runInBackground
                scheduler.runOnMain {
                    if (expected == generation && !closed) content = HealthContent.Failed(error.kind)
                }
                return@runInBackground
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                content = HealthContent.Loaded(outcome, healthLayout(outcome))
            }
        }
    }

    private fun clear() {
        generation += 1
        content = HealthContent.Loading
    }

    override fun onCleared() = release()

    fun release() {
        closed = true
        shown = false
        removeLockListener()
        clear()
        scheduler.shutdown()
    }
}
