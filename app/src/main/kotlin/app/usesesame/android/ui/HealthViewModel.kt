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
import app.usesesame.android.vault.ReuseGroup
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

sealed interface HealthContent {
    data object Loading : HealthContent

    class Loaded(val report: HealthReport, val layout: HealthLayout) : HealthContent

    class Failed(val kind: VaultErrorKind) : HealthContent
}

class HealthRow(val item: HealthItem, val kinds: List<FindingKind>)

class HealthSet(val heading: String?, val rows: List<HealthRow>)

class HealthSection(val title: String, val hint: String?, val count: Int, val sets: List<HealthSet>)

class HealthLayout(
    val everything: List<HealthRow>,
    val kinds: Map<FindingKind, List<HealthRow>>,
    val reused: List<HealthSet>,
    val passed: List<FindingKind>,
) {
    val first: HealthItem? get() = everything.firstOrNull()?.item

    fun shown(chosen: FindingKind?): FindingKind? =
        if (kinds.size == 1 || everything.isEmpty()) kinds.keys.firstOrNull() else chosen?.takeIf { it in kinds }

    fun sections(chosen: FindingKind?): List<HealthSection> {
        if (chosen != null) {
            val rows = kinds.getValue(chosen)
            val sets = if (chosen == FindingKind.Reused) reused else listOf(HealthSet(null, rows))
            return listOf(HealthSection(HealthCopy.title(chosen), HealthCopy.hint(chosen), rows.size, sets))
        }
        val (urgent, later) = everything.partition { it.kinds.first().urgent }
        return listOf(HealthCopy.FIRST to urgent, HealthCopy.LATER to later)
            .filter { (_, rows) -> rows.isNotEmpty() }
            .map { (title, rows) -> HealthSection(title, null, rows.size, listOf(HealthSet(null, rows))) }
    }
}

fun healthLayout(report: HealthReport): HealthLayout {
    val found = report.categories.filter { it.items.isNotEmpty() }
    val problems = found.filter { it.kind != FindingKind.TwoFactorSite }
    val kindsById = problems
        .flatMap { category -> category.items.map { it.id to category.kind } }
        .groupBy({ it.first }, { it.second })
    val rows = found.associate { category ->
        category.kind to category.items.map { HealthRow(it, kindsById[it.id].orEmpty()) }
    }
    return HealthLayout(
        everything = problems.flatMap { rows.getValue(it.kind) }.distinctBy { it.item.id },
        kinds = rows,
        reused = reusedSets(rows[FindingKind.Reused].orEmpty(), report.reuseGroups),
        passed = report.categories.filter { it.items.isEmpty() }.map { it.kind },
    )
}

private fun reusedSets(rows: List<HealthRow>, groups: List<ReuseGroup>): List<HealthSet> {
    val byId = rows.associateBy { it.item.id }
    val sets = groups.sortedBy { it.group }
        .map { group -> group.itemIds.mapNotNull(byId::get) }
        .filter { it.isNotEmpty() }
    val rest = rows - sets.flatten().toSet()
    return sets.map { HealthSet(HealthCopy.sameOn(it.size), it) } +
        listOf(HealthSet(null, rest)).filter { it.rows.isNotEmpty() }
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
