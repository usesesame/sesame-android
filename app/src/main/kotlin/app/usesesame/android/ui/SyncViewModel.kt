package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.sync.SyncBlocker
import app.usesesame.android.sync.SyncController
import app.usesesame.android.sync.SyncErrorKind
import app.usesesame.android.sync.SyncOverview
import app.usesesame.android.sync.SyncRunSummary
import app.usesesame.android.sync.toSyncErrorKind
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConflictDetails
import uniffi.sesame_mobile.SyncInspection
import uniffi.sesame_mobile.SyncOutcome

enum class SyncServerChoice {
    Official,
    SelfHosted,
}

enum class SyncProblemKind {
    IdentityLost,
    Removed,
    Incompatible,
    Offline,
    ServerRefused,
    Fork,
    Internal,
    TryLater,
    TooLarge,
    LinkEnded,
    OtherVault,
    OtherKey,
    KeysUnusable,
    HistoryNotKept,
    JoinOvertaken,
    WaitingForNewKey,
}

enum class SyncKitKind {
    Joined,
    NewKey,
    Pending,
}

sealed interface SyncStage {
    data object Loading : SyncStage

    data class NotLinked(
        val choice: SyncServerChoice = SyncServerChoice.Official,
        val inspection: SyncInspection? = null,
        val checkedInput: String? = null,
        val checking: Boolean = false,
        val linking: Boolean = false,
        val error: String? = null,
    ) : SyncStage

    data class LinkedNotJoined(
        val overview: SyncOverview,
        val waiting: Boolean = false,
        val error: String? = null,
    ) : SyncStage {
        val replaceWarning: String? get() = SyncCopy.joinWarning(overview.phoneItemCount)
    }

    data class Joined(
        val overview: SyncOverview,
        val run: SyncRunSummary?,
        val busy: Boolean = false,
        val notice: String? = null,
        val error: String? = null,
    ) : SyncStage

    data class Conflict(
        val details: SyncConflictDetails?,
        val loading: Boolean = false,
        val resolving: Boolean = false,
        val error: String? = null,
    ) : SyncStage

    data class NeedsNewKey(
        val working: Boolean = false,
        val passwordError: String? = null,
        val unfinished: Boolean = false,
    ) : SyncStage

    data class ShowKit(
        val kit: ByteArray,
        val kind: SyncKitKind,
        val error: String? = null,
    ) : SyncStage

    data class Backups(
        val backups: List<SyncConflictBackup>? = null,
        val loading: Boolean = false,
        val confirming: SyncConflictBackup? = null,
        val restoring: Boolean = false,
        val error: String? = null,
    ) : SyncStage

    data class Leave(
        val working: Boolean = false,
        val error: String? = null,
        val stopJoining: Boolean = false,
    ) : SyncStage

    data class Unlink(
        val working: Boolean = false,
        val error: String? = null,
    ) : SyncStage

    data class Problem(
        val kind: SyncProblemKind,
        val detail: String? = null,
    ) : SyncStage
}

class SyncViewModel(
    private val controller: SyncController,
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    var stage by mutableStateOf<SyncStage>(SyncStage.Loading)
        private set
    var overview by mutableStateOf<SyncOverview?>(null)
        private set

    private var generation = 0
    private var closed = false
    private var staleReloads = 0
    private var loadGeneration: Int? = null
    private var keptKit: ByteArray? = null
    private var acknowledging = false
    private val removeLockListener = sessions.addLockListener {
        scheduler.runOnMain { invalidated() }
    }

    val summary: String?
        get() = when (stage) {
            SyncStage.Loading -> null
            is SyncStage.NotLinked -> SyncCopy.SUMMARY_NOT_LINKED
            is SyncStage.LinkedNotJoined -> SyncCopy.SUMMARY_LINKED
            is SyncStage.Joined -> SyncCopy.SUMMARY_JOINED
            is SyncStage.Conflict -> SyncCopy.SUMMARY_CONFLICT
            is SyncStage.NeedsNewKey -> SyncCopy.SUMMARY_KEY
            is SyncStage.Backups, is SyncStage.Leave, is SyncStage.Unlink -> SyncCopy.SUMMARY_JOINED
            is SyncStage.ShowKit -> if ((stage as SyncStage.ShowKit).kind == SyncKitKind.NewKey) {
                SyncCopy.SUMMARY_KEY
            } else {
                SyncCopy.SUMMARY_JOINED
            }
            is SyncStage.Problem -> SyncCopy.SUMMARY_ATTENTION
        }

    fun open() {
        if (closed || stage is SyncStage.ShowKit) return
        if (loadGeneration == generation) return
        staleReloads = 0
        reload()
    }

    fun reload(notice: String? = null) {
        if (closed) return
        val expected = ++generation
        loadGeneration = expected
        stage = SyncStage.Loading
        controller.load { result ->
            if (loadGeneration == expected) loadGeneration = null
            if (!isCurrent(expected)) return@load
            result.fold(
                onSuccess = {
                    staleReloads = 0
                    applyOverview(it, notice)
                },
                onFailure = {
                    if (it.toSyncErrorKind() == SyncErrorKind.Stale && staleReloads < 2) {
                        staleReloads += 1
                        reload(notice)
                    } else {
                        staleReloads = 0
                        stage = problemFor(it)
                    }
                },
            )
        }
    }

    fun selectServer(choice: SyncServerChoice) {
        val current = stage as? SyncStage.NotLinked ?: return
        if (current.checking || current.linking) return
        stage = current.copy(choice = choice, inspection = null, checkedInput = null, error = null)
    }

    fun inspectServer(address: String) {
        val current = stage as? SyncStage.NotLinked ?: return
        if (current.checking || current.linking) return
        stage = current.copy(checking = true, inspection = null, checkedInput = null, error = null)
        val expected = generation
        controller.inspectServer(address) { result ->
            if (!isCurrent(expected)) return@inspectServer
            val shown = stage as? SyncStage.NotLinked ?: return@inspectServer
            result.fold(
                onSuccess = {
                    stage = shown.copy(
                        checking = false,
                        inspection = it,
                        checkedInput = address,
                        error = null,
                    )
                },
                onFailure = { stage = shown.copy(checking = false, error = SyncCopy.errorMessage(it)) },
            )
        }
    }

    fun linkOfficial(code: ByteArray) {
        val current = stage as? SyncStage.NotLinked ?: run {
            code.fill(0)
            return
        }
        if (current.choice != SyncServerChoice.Official || current.checking || current.linking) {
            code.fill(0)
            return
        }
        val text = String(code, Charsets.UTF_8)
        code.fill(0)
        stage = current.copy(linking = true, error = null)
        val expected = generation
        controller.linkOfficial(text, SyncCopy.DEVICE_NAME) { result ->
            if (!isCurrent(expected)) return@linkOfficial
            result.fold(
                onSuccess = { reload() },
                onFailure = {
                    val shown = stage as? SyncStage.NotLinked ?: return@linkOfficial
                    stage = shown.copy(linking = false, error = SyncCopy.errorMessage(it))
                },
            )
        }
    }

    fun linkCustomServer(code: ByteArray) {
        val current = stage as? SyncStage.NotLinked ?: run {
            code.fill(0)
            return
        }
        val inspection = current.inspection
        if (inspection == null || current.checking || current.linking) {
            code.fill(0)
            return
        }
        val text = String(code, Charsets.UTF_8)
        code.fill(0)
        stage = current.copy(linking = true, error = null)
        val expected = generation
        controller.linkCustomServer(
            input = current.checkedInput ?: inspection.address,
            code = text,
            confirmedFingerprint = inspection.fingerprint,
            deviceName = SyncCopy.DEVICE_NAME,
        ) { result ->
            if (!isCurrent(expected)) return@linkCustomServer
            result.fold(
                onSuccess = { reload() },
                onFailure = {
                    val shown = stage as? SyncStage.NotLinked ?: return@linkCustomServer
                    stage = shown.copy(linking = false, error = SyncCopy.errorMessage(it))
                },
            )
        }
    }

    fun keepRecoveryKit(kit: ByteArray) {
        keptKit?.fill(0)
        keptKit = if (closed) {
            kit.fill(0)
            null
        } else {
            kit
        }
    }

    fun join(code: ByteArray, masterPassword: ByteArray) {
        val current = stage as? SyncStage.LinkedNotJoined
        if (current == null || current.waiting) {
            code.fill(0)
            masterPassword.fill(0)
            return
        }
        val text = String(code, Charsets.UTF_8)
        code.fill(0)
        stage = current.copy(waiting = true, error = null)
        val expected = generation
        controller.join(text, SyncCopy.DEVICE_NAME, masterPassword, keptKit?.copyOf()) { result ->
            if (!isCurrent(expected)) return@join
            val shown = stage as? SyncStage.LinkedNotJoined ?: return@join
            result.fold(
                onSuccess = { joined ->
                    keptKit?.fill(0)
                    keptKit = null
                    val kit = joined.recoveryKit
                    if (kit == null) {
                        reload(SyncCopy.JOINED_NOTICE)
                    } else {
                        stage = SyncStage.ShowKit(kit.toByteArray(Charsets.UTF_8), SyncKitKind.Joined)
                    }
                },
                onFailure = {
                    val problem = problemOrNull(it)
                    stage = problem ?: shown.copy(waiting = false, error = SyncCopy.joinError(it))
                },
            )
        }
    }

    fun cancelJoin() {
        val current = stage as? SyncStage.LinkedNotJoined ?: return
        if (!current.waiting) return
        generation += 1
        controller.cancelJoin()
        stage = current.copy(waiting = false, error = null)
    }

    fun retry() {
        if (stage !is SyncStage.Problem) return
        staleReloads = 0
        val expected = ++generation
        loadGeneration = expected
        stage = SyncStage.Loading
        controller.load { result ->
            if (loadGeneration == expected) loadGeneration = null
            if (!isCurrent(expected)) return@load
            result.fold(
                onSuccess = {
                    applyOverview(it, null) { if (stage is SyncStage.Joined) syncNow() }
                },
                onFailure = { stage = problemFor(it) },
            )
        }
    }

    fun syncNow() {
        val current = stage as? SyncStage.Joined ?: return
        if (current.busy) return
        stage = current.copy(busy = true, error = null, notice = null)
        val expected = generation
        controller.syncNow { result ->
            if (!isCurrent(expected)) return@syncNow
            result.fold(
                onSuccess = { run -> applyRun(run) },
                onFailure = {
                    val problem = problemOrNull(it)
                    stage = if (problem != null) {
                        problem
                    } else {
                        val shown = stage as? SyncStage.Joined ?: return@syncNow
                        shown.copy(busy = false, error = SyncCopy.errorMessage(it))
                    }
                },
            )
        }
    }

    fun loadConflictDetails() {
        val current = stage as? SyncStage.Conflict ?: return
        if (current.loading) return
        stage = current.copy(loading = true, error = null)
        val expected = generation
        controller.conflictDetails { result ->
            if (!isCurrent(expected)) return@conflictDetails
            val shown = stage as? SyncStage.Conflict ?: return@conflictDetails
            result.fold(
                onSuccess = { stage = shown.copy(details = it, loading = false) },
                onFailure = {
                    val problem = problemOrNull(it)
                    stage = problem ?: shown.copy(loading = false, error = SyncCopy.errorMessage(it))
                },
            )
        }
    }

    fun resolveConflict(keep: SyncConflictChoice) {
        val current = stage as? SyncStage.Conflict ?: return
        if (current.resolving) return
        stage = current.copy(resolving = true, error = null)
        val expected = generation
        controller.resolveConflict(keep) { result ->
            if (!isCurrent(expected)) return@resolveConflict
            result.fold(
                onSuccess = {
                    reload(
                        if (keep == SyncConflictChoice.THIS_DEVICE) {
                            SyncCopy.KEPT_THIS_PHONE
                        } else {
                            SyncCopy.KEPT_OTHER_DEVICE
                        },
                    )
                },
                onFailure = {
                    val problem = problemOrNull(it)
                    if (problem != null) {
                        stage = problem
                    } else {
                        val shown = stage as? SyncStage.Conflict ?: return@resolveConflict
                        stage = shown.copy(resolving = false, error = SyncCopy.errorMessage(it))
                    }
                },
            )
        }
    }

    fun takeNewKey(masterPassword: ByteArray) {
        val current = stage as? SyncStage.NeedsNewKey ?: run {
            masterPassword.fill(0)
            return
        }
        if (current.working) {
            masterPassword.fill(0)
            return
        }
        stage = current.copy(working = true, passwordError = null)
        val expected = generation
        controller.takeNewKey(masterPassword) { result ->
            if (!isCurrent(expected)) return@takeNewKey
            result.fold(
                onSuccess = {
                    stage = SyncStage.ShowKit(it.recoveryKit.toByteArray(Charsets.UTF_8), SyncKitKind.NewKey)
                },
                onFailure = {
                    val problem = problemOrNull(it)
                    if (it.toSyncErrorKind() == SyncErrorKind.KeyChangeUnfinished) {
                        showKitOrFinishKeyChange()
                    } else if (problem != null) {
                        stage = problem
                    } else {
                        val shown = stage as? SyncStage.NeedsNewKey ?: return@takeNewKey
                        stage = shown.copy(
                            working = false,
                            passwordError = if (it.toSyncErrorKind() == SyncErrorKind.InvalidInput) {
                                SyncCopy.PASSWORD_WRONG
                            } else {
                                SyncCopy.errorMessage(it)
                            },
                        )
                    }
                },
            )
        }
    }

    fun continueAfterKit() {
        if (stage !is SyncStage.ShowKit || acknowledging) return
        acknowledging = true
        val expected = generation
        controller.acknowledgeRecoveryKit { result ->
            acknowledging = false
            if (!isCurrent(expected)) return@acknowledgeRecoveryKit
            val shown = stage as? SyncStage.ShowKit ?: return@acknowledgeRecoveryKit
            result.fold(
                onSuccess = {
                    shown.kit.fill(0)
                    reload(
                        if (shown.kind == SyncKitKind.Joined) {
                            SyncCopy.JOINED_NOTICE
                        } else {
                            SyncCopy.NEW_KEY_NOTICE
                        },
                    )
                },
                onFailure = { stage = shown.copy(error = SyncCopy.KIT_NOT_CONFIRMED) },
            )
        }
    }

    fun openBackups() {
        val current = stage as? SyncStage.Joined ?: return
        stage = SyncStage.Backups(loading = true)
        val expected = generation
        controller.listConflictBackups { result ->
            if (!isCurrent(expected)) return@listConflictBackups
            val shown = stage as? SyncStage.Backups ?: return@listConflictBackups
            result.fold(
                onSuccess = { stage = shown.copy(backups = it, loading = false) },
                onFailure = { stage = shown.copy(loading = false, error = SyncCopy.errorMessage(it)) },
            )
        }
    }

    fun requestRestore(backup: SyncConflictBackup) {
        val current = stage as? SyncStage.Backups ?: return
        if (current.restoring || !backup.readable) return
        stage = current.copy(confirming = backup, error = null)
    }

    fun cancelRestore() {
        val current = stage as? SyncStage.Backups ?: return
        if (current.restoring) return
        stage = current.copy(confirming = null)
    }

    fun confirmRestore() {
        val current = stage as? SyncStage.Backups ?: return
        val backup = current.confirming ?: return
        if (current.restoring) return
        stage = current.copy(restoring = true, error = null)
        val expected = generation
        controller.restoreConflictBackup(backup.name) { result ->
            if (!isCurrent(expected)) return@restoreConflictBackup
            result.fold(
                onSuccess = { reload(SyncCopy.RESTORED) },
                onFailure = {
                    val shown = stage as? SyncStage.Backups ?: return@restoreConflictBackup
                    stage = shown.copy(restoring = false, error = SyncCopy.errorMessage(it))
                },
            )
        }
    }

    fun requestLeave() {
        if (stage !is SyncStage.Joined) return
        stage = SyncStage.Leave()
    }

    fun requestStopJoining() {
        if ((stage as? SyncStage.Problem)?.kind != SyncProblemKind.JoinOvertaken) return
        stage = SyncStage.Leave(stopJoining = true)
    }

    fun leave(masterPassword: ByteArray) {
        val current = stage as? SyncStage.Leave ?: run {
            masterPassword.fill(0)
            return
        }
        if (current.working) {
            masterPassword.fill(0)
            return
        }
        stage = current.copy(working = true, error = null)
        val expected = generation
        controller.leave(masterPassword) { result ->
            if (!isCurrent(expected)) return@leave
            result.fold(
                onSuccess = { reload(if (current.stopJoining) SyncCopy.JOIN_STOPPED else SyncCopy.LEFT) },
                onFailure = {
                    val problem = problemOrNull(it)
                    if (it.toSyncErrorKind() == SyncErrorKind.KeyChangeUnfinished) {
                        showKitOrFinishKeyChange()
                    } else if (problem != null) {
                        stage = problem
                    } else {
                        val shown = stage as? SyncStage.Leave ?: return@leave
                        stage = shown.copy(
                            working = false,
                            error = if (it.toSyncErrorKind() == SyncErrorKind.InvalidInput) {
                                SyncCopy.PASSWORD_WRONG
                            } else {
                                SyncCopy.errorMessage(it)
                            },
                        )
                    }
                },
            )
        }
    }

    fun requestUnlink() {
        stage = SyncStage.Unlink()
    }

    fun unlink() {
        val current = stage as? SyncStage.Unlink ?: return
        if (current.working) return
        stage = current.copy(working = true, error = null)
        val expected = generation
        controller.unlink { result ->
            if (!isCurrent(expected)) return@unlink
            result.fold(
                onSuccess = { reload(SyncCopy.UNLINKED) },
                onFailure = {
                    val shown = stage as? SyncStage.Unlink ?: return@unlink
                    if (it.toSyncErrorKind() == SyncErrorKind.KeyChangeUnfinished) {
                        showKitOrFinishKeyChange()
                    } else {
                        stage = shown.copy(working = false, error = SyncCopy.errorMessage(it))
                    }
                },
            )
        }
    }

    fun leave() {
        if (closed) return
        generation += 1
        staleReloads = 0
        if ((stage as? SyncStage.LinkedNotJoined)?.waiting == true) controller.cancelJoin()
        clearSecrets()
        stage = SyncStage.Loading
        overview = null
    }

    fun back(): Boolean {
        return when (val current = stage) {
            is SyncStage.NotLinked -> when {
                current.checking || current.linking -> true
                current.inspection != null || current.error != null -> {
                    stage = current.copy(inspection = null, checkedInput = null, error = null)
                    true
                }
                else -> false
            }
            is SyncStage.Joined -> current.busy
            is SyncStage.Conflict -> current.resolving
            is SyncStage.NeedsNewKey -> current.working
            is SyncStage.Backups -> when {
                current.restoring -> true
                current.confirming != null -> {
                    stage = current.copy(confirming = null)
                    true
                }
                else -> {
                    stage = joinedStage()
                    true
                }
            }
            is SyncStage.Leave, is SyncStage.Unlink -> {
                if (currentWorking(current)) {
                    true
                } else {
                    reload()
                    true
                }
            }
            else -> false
        }
    }

    private fun currentWorking(stage: SyncStage): Boolean = when (stage) {
        is SyncStage.Leave -> stage.working
        is SyncStage.Unlink -> stage.working
        else -> false
    }

    private fun applyRun(run: SyncRunSummary) {
        when (run.outcome) {
            SyncOutcome.CONFLICT -> {
                stage = SyncStage.Conflict(details = null, loading = false)
                loadConflictDetails()
            }
            SyncOutcome.NEEDS_NEW_KEY -> stage = SyncStage.NeedsNewKey()
            SyncOutcome.IDENTITY_LOST -> stage = SyncStage.Problem(SyncProblemKind.IdentityLost)
            SyncOutcome.LEFT_OR_REMOVED -> stage = SyncStage.Problem(SyncProblemKind.Removed)
            SyncOutcome.INCOMPATIBLE_VERSION -> stage = SyncStage.Problem(SyncProblemKind.Incompatible)
            SyncOutcome.OFFLINE -> stage = SyncStage.Problem(SyncProblemKind.Offline)
            SyncOutcome.SERVER_REFUSED -> stage = SyncStage.Problem(SyncProblemKind.ServerRefused)
            SyncOutcome.FORK_ALARM -> stage = SyncStage.Problem(SyncProblemKind.Fork)
            SyncOutcome.TRY_LATER -> stage = SyncStage.Problem(
                SyncProblemKind.TryLater,
                SyncCopy.retryIn(run.retryAfterSecs),
            )
            SyncOutcome.TOO_LARGE -> stage = SyncStage.Problem(SyncProblemKind.TooLarge)
            SyncOutcome.LINK_ENDED -> stage = SyncStage.Problem(SyncProblemKind.LinkEnded)
            SyncOutcome.OTHER_VAULT -> stage = SyncStage.Problem(SyncProblemKind.OtherVault)
            SyncOutcome.OTHER_KEY -> stage = SyncStage.Problem(SyncProblemKind.OtherKey)
            SyncOutcome.KEYS_UNUSABLE -> stage = SyncStage.Problem(SyncProblemKind.KeysUnusable)
            SyncOutcome.HISTORY_NOT_KEPT -> stage = SyncStage.Problem(SyncProblemKind.HistoryNotKept)
            SyncOutcome.WAITING_FOR_NEW_KEY -> stage = SyncStage.Problem(
                SyncProblemKind.WaitingForNewKey,
                SyncCopy.retryIn(run.retryAfterSecs),
            )
            else -> {
                val loaded = overview ?: return
                stage = SyncStage.Joined(
                    overview = loaded,
                    run = run,
                    notice = null,
                    error = null,
                )
            }
        }
    }

    private fun showKitOrFinishKeyChange() {
        val expected = generation
        controller.pendingRecoveryKit { result ->
            if (!isCurrent(expected)) return@pendingRecoveryKit
            val kit = result.getOrNull()
            stage = if (kit != null) {
                SyncStage.ShowKit(kit.recoveryKit.toByteArray(Charsets.UTF_8), SyncKitKind.Pending)
            } else {
                SyncStage.NeedsNewKey(unfinished = true)
            }
        }
    }

    private fun applyOverview(loaded: SyncOverview, notice: String?, onApplied: () -> Unit = {}) {
        overview = loaded
        if (!loaded.configured || !loaded.joined) {
            applyLoaded(loaded, notice)
            onApplied()
            return
        }
        val expected = generation
        controller.pendingRecoveryKit { result ->
            if (!isCurrent(expected)) return@pendingRecoveryKit
            val kit = result.getOrNull()
            if (kit != null) {
                stage = SyncStage.ShowKit(kit.recoveryKit.toByteArray(Charsets.UTF_8), SyncKitKind.Pending)
            } else {
                applyLoaded(loaded, notice)
                onApplied()
            }
        }
    }

    private fun applyLoaded(loaded: SyncOverview, notice: String?) {
        val next: SyncStage = when {
            !loaded.configured -> SyncStage.NotLinked()
            loaded.joined && !loaded.identityPresent -> SyncStage.Problem(SyncProblemKind.IdentityLost)
            loaded.blocker == SyncBlocker.IdentityLost -> SyncStage.Problem(SyncProblemKind.IdentityLost)
            loaded.blocker == SyncBlocker.Removed -> SyncStage.Problem(SyncProblemKind.Removed)
            loaded.blocker == SyncBlocker.OtherVault -> SyncStage.Problem(SyncProblemKind.OtherVault)
            loaded.blocker == SyncBlocker.OtherKey -> SyncStage.Problem(SyncProblemKind.OtherKey)
            loaded.blocker == SyncBlocker.KeysUnusable -> SyncStage.Problem(SyncProblemKind.KeysUnusable)
            loaded.blocker == SyncBlocker.HistoryNotKept -> SyncStage.Problem(SyncProblemKind.HistoryNotKept)
            loaded.blocker == SyncBlocker.Conflict -> SyncStage.Conflict(details = null, loading = false)
            loaded.blocker == SyncBlocker.NeedsNewKey -> SyncStage.NeedsNewKey()
            !loaded.joined -> SyncStage.LinkedNotJoined(loaded)
            else -> SyncStage.Joined(
                overview = loaded,
                run = controller.lastRun(),
                notice = notice,
                error = null,
            )
        }
        stage = next
        if (next is SyncStage.Conflict) loadConflictDetails()
    }

    private fun joinedStage(): SyncStage {
        val loaded = overview ?: return SyncStage.Loading
        return SyncStage.Joined(loaded, controller.lastRun())
    }

    private fun problemFor(error: Throwable): SyncStage = problemOrNull(error)
        ?: SyncStage.Problem(SyncProblemKind.Internal, SyncCopy.errorMessage(error))

    private fun problemOrNull(error: Throwable): SyncStage? = when (error.toSyncErrorKind()) {
        SyncErrorKind.Offline -> SyncStage.Problem(SyncProblemKind.Offline)
        SyncErrorKind.ServerRefused -> SyncStage.Problem(SyncProblemKind.ServerRefused)
        SyncErrorKind.Incompatible -> SyncStage.Problem(SyncProblemKind.Incompatible)
        SyncErrorKind.IdentityLost -> SyncStage.Problem(SyncProblemKind.IdentityLost)
        SyncErrorKind.Fork -> SyncStage.Problem(SyncProblemKind.Fork)
        SyncErrorKind.TryLater -> SyncStage.Problem(SyncProblemKind.TryLater)
        SyncErrorKind.TooLarge -> SyncStage.Problem(SyncProblemKind.TooLarge)
        SyncErrorKind.LinkEnded -> SyncStage.Problem(SyncProblemKind.LinkEnded)
        SyncErrorKind.OtherVault -> SyncStage.Problem(SyncProblemKind.OtherVault)
        SyncErrorKind.OtherKey -> SyncStage.Problem(SyncProblemKind.OtherKey)
        SyncErrorKind.KeysUnusable -> SyncStage.Problem(SyncProblemKind.KeysUnusable)
        SyncErrorKind.HistoryNotKept -> SyncStage.Problem(SyncProblemKind.HistoryNotKept)
        SyncErrorKind.JoinOvertaken -> SyncStage.Problem(SyncProblemKind.JoinOvertaken)
        else -> null
    }

    private fun isCurrent(expected: Int): Boolean = !closed && expected == generation

    private fun invalidated() {
        if (closed) return
        generation += 1
        staleReloads = 0
        if ((stage as? SyncStage.LinkedNotJoined)?.waiting == true) controller.cancelJoin()
        clearSecrets()
        stage = SyncStage.Loading
        overview = null
    }

    private fun clearSecrets() {
        (stage as? SyncStage.ShowKit)?.kit?.fill(0)
        keptKit?.fill(0)
        keptKit = null
    }

    override fun onCleared() {
        release()
    }

    fun release() {
        if (closed) return
        closed = true
        generation += 1
        removeLockListener()
        if ((stage as? SyncStage.LinkedNotJoined)?.waiting == true) controller.cancelJoin()
        clearSecrets()
        scheduler.shutdown()
    }
}
