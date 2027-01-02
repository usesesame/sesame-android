package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.BuildConfig
import app.usesesame.android.pclink.PcCandidate
import app.usesesame.android.pclink.PcDiscoveredPc
import app.usesesame.android.pclink.PcEndpoint
import app.usesesame.android.pclink.PcEndpointPolicy
import app.usesesame.android.pclink.PcLinkBrokenReason
import app.usesesame.android.pclink.PcLinkController
import app.usesesame.android.pclink.PcLinkErrorKind
import app.usesesame.android.pclink.PcLinkException
import app.usesesame.android.pclink.PcLinkLoad
import app.usesesame.android.pclink.PcLinkRecord
import app.usesesame.android.pclink.PcPairingAttempt
import app.usesesame.android.pclink.PcPairingOutcome
import app.usesesame.android.pclink.PcPairingPoll
import app.usesesame.android.pclink.PcTransferControl
import app.usesesame.android.pclink.PcWire
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.ImportedVault
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository

sealed interface PcLinkStage {
    data object Loading : PcLinkStage

    data object Overview : PcLinkStage

    data class Endpoint(
        val host: String,
        val port: String,
        val pin: String,
        val fromDiscovery: Boolean,
        val linked: Boolean,
    ) : PcLinkStage

    data class Waiting(
        val phoneFingerprint: String,
        val secondsLeft: Int,
        val label: String,
    ) : PcLinkStage

    data class PendingCommit(val record: PcLinkRecord, val retrying: Boolean) : PcLinkStage

    data object Retrieving : PcLinkStage

    data class CandidatePassword(
        val candidate: PcCandidate,
        val firstImport: Boolean,
        val checking: Boolean,
    ) : PcLinkStage

    data class Review(
        val candidate: PcCandidate,
        val inspection: BackupInspection,
        val replacing: Boolean,
    ) : PcLinkStage
}

class PcLinkViewModel(
    private val controller: PcLinkController,
    private val sessions: SessionHolder,
    private val repository: VaultRepository,
    private val scheduler: SearchScheduler,
    val pairingOffered: Boolean = BuildConfig.pcLinkOffered,
) : ViewModel() {
    var link by mutableStateOf<PcLinkLoad?>(null)
        private set
    var discovered by mutableStateOf<List<PcDiscoveredPc>>(emptyList())
        private set
    var discoveryBusy by mutableStateOf(false)
        private set
    var stage by mutableStateOf<PcLinkStage>(PcLinkStage.Loading)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var passwordError by mutableStateOf<String?>(null)
        private set
    var firstImportComplete by mutableStateOf(false)
        private set

    private var pairingAttempt: PcPairingAttempt? = null
    private var pollHandle: (() -> Unit)? = null
    private var retrievalControl: PcTransferControl? = null
    private var startingPairing = false
    private var forgetting = false
    private var generation = 0
    private var closed = false
    private var loadGeneration: Int? = null
    private val removeLockListener = sessions.addLockListener {
        scheduler.runOnMain { invalidated() }
    }

    val reachable: Boolean
        get() = pairingOffered || link is PcLinkLoad.Linked || link is PcLinkLoad.Broken

    val summary: String?
        get() = when (val loaded = link) {
            null -> null
            PcLinkLoad.None -> PcLinkCopy.NOT_LINKED
            is PcLinkLoad.Linked ->
                if (loaded.record.active) PcLinkCopy.linked(loaded.record.vaultName) else PcLinkCopy.PENDING
            is PcLinkLoad.Broken -> PcLinkCopy.BROKEN
        }

    fun open() {
        if (closed || link != null) return
        if (loadGeneration == generation) return
        reload()
    }

    fun reload() {
        if (closed) return
        val expected = generation
        loadGeneration = expected
        scheduler.runInBackground {
            val loaded = runCatching { controller.load() }
            scheduler.runOnMain {
                if (loadGeneration == expected) loadGeneration = null
                if (expected != generation || closed) return@runOnMain
                loaded.fold(
                    onSuccess = {
                        link = it
                        if (stage == PcLinkStage.Loading) stage = PcLinkStage.Overview
                    },
                    onFailure = {
                        link = PcLinkLoad.Broken(PcLinkBrokenReason.MissingRecord)
                        stage = PcLinkStage.Overview
                    },
                )
            }
        }
    }

    fun discover() {
        if (closed || discoveryBusy) return
        discoveryBusy = true
        error = null
        notice = null
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.discover() }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                discoveryBusy = false
                result.fold(
                    onSuccess = {
                        discovered = it
                        if (it.isEmpty()) notice = PcLinkCopy.NO_PCS
                    },
                    onFailure = { error = PcLinkCopy.errorMessage(it) },
                )
            }
        }
    }

    fun chooseDiscovered(pc: PcDiscoveredPc) {
        if (closed) return
        val pairingPort = pc.pairingPort ?: return
        clearMessages()
        stage = PcLinkStage.Endpoint(
            host = pc.endpoint.host.withScope(pc.endpoint.scope),
            port = pairingPort.toString(),
            pin = pc.desktopPin,
            fromDiscovery = true,
            linked = false,
        )
    }

    fun enterAddress(record: PcLinkRecord? = null) {
        if (closed) return
        clearMessages()
        stage = if (record == null) {
            PcLinkStage.Endpoint("", "", "", false, false)
        } else {
            PcLinkStage.Endpoint(
                host = record.host.withScope(record.scope),
                port = record.retrievalPort.toString(),
                pin = record.desktopPin,
                fromDiscovery = false,
                linked = true,
            )
        }
    }

    fun startPairing(host: String, port: String, pin: String, label: String, code: ByteArray) {
        if (closed || startingPairing) {
            code.fill(0)
            return
        }
        startingPairing = true
        clearMessages()
        val expected = generation
        scheduler.runInBackground {
            val result = try {
                val endpoint = PcEndpointPolicy.parse(host, port)
                Result.success(controller.startPairing(endpoint, pin, label, code))
            } catch (failure: Exception) {
                Result.failure(failure)
            } finally {
                code.fill(0)
            }
            scheduler.runOnMain {
                startingPairing = false
                if (expected != generation || closed) {
                    result.getOrNull()?.let { controller.cancelPairing(it) }
                    return@runOnMain
                }
                result.fold(
                    onSuccess = {
                        pairingAttempt = it
                        stage = PcLinkStage.Waiting(
                            phoneFingerprint = PcWire.sha256Hex(it.publicPoint),
                            secondsLeft = controller.pairingSecondsLeft(it),
                            label = it.label,
                        )
                        schedulePoll()
                    },
                    onFailure = { error = PcLinkCopy.errorMessage(it) },
                )
            }
        }
    }

    private fun schedulePoll() {
        pollHandle?.invoke()
        pollHandle = scheduler.postDelayed(POLL_INTERVAL_MS) { pollPairing() }
    }

    fun pollPairing() {
        val attempt = pairingAttempt ?: return
        if (closed) return
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.pollPairing(attempt) }
            scheduler.runOnMain {
                if (expected != generation || closed || pairingAttempt !== attempt) return@runOnMain
                result.fold(
                    onSuccess = { poll -> handlePoll(attempt, poll) },
                    onFailure = { failPairing(attempt, it) },
                )
            }
        }
    }

    private fun handlePoll(attempt: PcPairingAttempt, poll: PcPairingPoll) {
        when (poll) {
            PcPairingPoll.Pending -> {
                stage = PcLinkStage.Waiting(
                    phoneFingerprint = PcWire.sha256Hex(attempt.publicPoint),
                    secondsLeft = controller.pairingSecondsLeft(attempt),
                    label = attempt.label,
                )
                schedulePoll()
            }
            is PcPairingPoll.Confirmed -> completePairing(attempt, poll)
            PcPairingPoll.Rejected -> failPairing(
                attempt,
                PcLinkException(PcLinkErrorKind.PcDenied),
            )
            PcPairingPoll.Expired -> failPairing(
                attempt,
                PcLinkException(PcLinkErrorKind.LinkExpired),
            )
        }
    }

    private fun completePairing(attempt: PcPairingAttempt, confirmed: PcPairingPoll.Confirmed) {
        pollHandle?.invoke()
        pollHandle = null
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.completePairing(attempt, confirmed.issued) }
            scheduler.runOnMain {
                if (expected != generation || closed) {
                    result.getOrNull()?.let { discardOutcome(it) }
                    return@runOnMain
                }
                result.fold(
                    onSuccess = { outcome ->
                        pairingAttempt = null
                        when (outcome) {
                            is PcPairingOutcome.Active -> {
                                link = PcLinkLoad.Linked(outcome.record)
                                stage = PcLinkStage.Overview
                                notice = PcLinkCopy.PAIRING_SAVED
                            }
                            is PcPairingOutcome.PendingCommit -> {
                                attempt.wipe()
                                link = PcLinkLoad.Linked(outcome.record)
                                stage = PcLinkStage.PendingCommit(outcome.record, retrying = false)
                            }
                        }
                    },
                    onFailure = { failPairing(attempt, it) },
                )
            }
        }
    }

    private fun discardOutcome(outcome: PcPairingOutcome) {
        if (outcome is PcPairingOutcome.PendingCommit) {
            controller.discardPending(outcome.record)
        }
    }

    private fun failPairing(attempt: PcPairingAttempt, failure: Throwable) {
        pollHandle?.invoke()
        pollHandle = null
        pairingAttempt = null
        scheduler.runInBackground { controller.cancelPairing(attempt) }
        stage = PcLinkStage.Overview
        error = PcLinkCopy.errorMessage(failure)
    }

    fun cancelPairing() {
        generation += 1
        pollHandle?.invoke()
        pollHandle = null
        val attempt = pairingAttempt ?: return
        pairingAttempt = null
        controller.cancelPairing(attempt)
        stage = PcLinkStage.Overview
        clearMessages()
        reload()
    }

    fun retryCommit() {
        val current = stage as? PcLinkStage.PendingCommit ?: return
        if (current.retrying) return
        stage = PcLinkStage.PendingCommit(current.record, retrying = true)
        error = null
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.retryCommit(current.record) }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = {
                        link = PcLinkLoad.Linked(it)
                        stage = PcLinkStage.Overview
                        notice = PcLinkCopy.PAIRING_SAVED
                    },
                    onFailure = {
                        val kind = (it as? PcLinkException)?.kind
                        if (kind == PcLinkErrorKind.LinkMissing || kind == PcLinkErrorKind.StaleAuthority) {
                            stage = PcLinkStage.Overview
                            reload()
                        } else {
                            stage = PcLinkStage.PendingCommit(current.record, retrying = false)
                        }
                        error = PcLinkCopy.errorMessage(it)
                    },
                )
            }
        }
    }

    fun discardPending() {
        val current = stage as? PcLinkStage.PendingCommit ?: return
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.discardPending(current.record) }
            val loaded = runCatching { controller.load() }.getOrNull()
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = { removed ->
                        link = if (removed) PcLinkLoad.None else loaded
                        stage = PcLinkStage.Overview
                        if (!removed) error = PcLinkCopy.FORGET_INCOMPLETE
                    },
                    onFailure = {
                        stage = PcLinkStage.Overview
                        error = PcLinkCopy.errorMessage(it)
                    },
                )
            }
        }
    }

    fun getLatest() {
        val loaded = link as? PcLinkLoad.Linked ?: return
        if (!loaded.record.active || stage != PcLinkStage.Overview) return
        clearMessages()
        val control = PcTransferControl()
        retrievalControl = control
        stage = PcLinkStage.Retrieving
        val expected = generation
        scheduler.runInBackground {
            val result = try {
                val candidate = controller.retrieve(loaded.record, control)
                Result.success(candidate to !repository.hasVault())
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            scheduler.runOnMain {
                retrievalControl = null
                if (expected != generation || closed) {
                    result.getOrNull()?.let { controller.discardCandidate(it.first) }
                    return@runOnMain
                }
                result.fold(
                    onSuccess = { (candidate, firstImport) ->
                        stage = PcLinkStage.CandidatePassword(candidate, firstImport, checking = false)
                    },
                    onFailure = {
                        stage = PcLinkStage.Overview
                        if ((it as? PcLinkException)?.kind != PcLinkErrorKind.Cancelled) {
                            error = PcLinkCopy.errorMessage(it)
                        }
                    },
                )
            }
        }
    }

    fun cancelRetrieval() {
        retrievalControl?.cancel()
    }

    fun checkCandidate(password: ByteArray) {
        val current = stage as? PcLinkStage.CandidatePassword ?: run {
            password.fill(0)
            return
        }
        if (current.checking) {
            password.fill(0)
            return
        }
        stage = current.copy(checking = true)
        passwordError = null
        error = null
        val expected = generation
        scheduler.runInBackground {
            val result = try {
                if (repository.hasVault()) {
                    CheckResult.Refresh(
                        controller.inspectCandidate(
                            record = (link as? PcLinkLoad.Linked)?.record
                                ?: throw PcLinkException(PcLinkErrorKind.LinkMissing),
                            candidate = current.candidate,
                            password = password,
                            snapshotAuthority = current.candidate.authority,
                        ),
                    )
                } else {
                    val record = (link as? PcLinkLoad.Linked)?.record
                        ?: throw PcLinkException(PcLinkErrorKind.LinkMissing)
                    val importPassword = password.copyOf()
                    val imported = try {
                        controller.importFirst(
                            record = record,
                            candidate = current.candidate,
                            password = importPassword,
                            snapshotAuthority = current.candidate.authority,
                        )
                    } finally {
                        importPassword.fill(0)
                    }
                    val unlockFailure = try {
                        sessions.unlock(repository.vaultPath, password.copyOf())
                        null
                    } catch (failure: Exception) {
                        failure
                    }
                    CheckResult.FirstImported(imported.imported, unlockFailure)
                }
            } catch (failure: Exception) {
                CheckResult.Failed(failure)
            } finally {
                password.fill(0)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                when (result) {
                    is CheckResult.Refresh -> refreshChecked(current, result.authentication)
                    is CheckResult.FirstImported -> firstImported(current, result)
                    is CheckResult.Failed -> checkFailed(current, result.failure)
                }
            }
        }
    }

    private fun refreshChecked(current: PcLinkStage.CandidatePassword, authentication: app.usesesame.android.pclink.PcCandidateAuthentication) {
        stage = PcLinkStage.Review(current.candidate, authentication.inspection, replacing = false)
        if (!authentication.retrievalTimeRecorded) notice = PcLinkCopy.RETRIEVAL_TIME_NOT_SAVED
        reload()
    }

    private fun firstImported(current: PcLinkStage.CandidatePassword, result: CheckResult.FirstImported) {
        firstImportComplete = true
        stage = PcLinkStage.Overview
        notice = if (result.unlockFailure == null) {
            PcLinkCopy.FIRST_IMPORT_DONE
        } else {
            PcLinkCopy.errorMessage(result.unlockFailure)
        }
        reload()
    }

    private fun checkFailed(current: PcLinkStage.CandidatePassword, failure: Throwable) {
        val kind = (failure as? VaultException)?.kind
        when (kind) {
            VaultErrorKind.BackupWrongSecret -> {
                passwordError = PcLinkCopy.errorMessage(failure)
                stage = current.copy(checking = false)
            }
            VaultErrorKind.PcVaultMismatch -> {
                stage = PcLinkStage.Overview
                error = PcLinkCopy.errorMessage(failure)
            }
            VaultErrorKind.Locked -> invalidated()
            else -> {
                stage = PcLinkStage.Overview
                error = PcLinkCopy.errorMessage(failure)
            }
        }
    }

    fun replaceCandidate() {
        val current = stage as? PcLinkStage.Review ?: return
        if (current.replacing) return
        stage = current.copy(replacing = true)
        error = null
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching {
                controller.replaceCandidate(current.candidate, current.inspection, current.candidate.authority)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = {
                        sessions.lock()
                        stage = PcLinkStage.Overview
                        notice = PcLinkCopy.REPLACED
                    },
                    onFailure = {
                        val kind = (it as? VaultException)?.kind
                        when (kind) {
                            VaultErrorKind.Locked -> invalidated()
                            VaultErrorKind.BackupStale,
                            VaultErrorKind.BackupCaseMismatch,
                            VaultErrorKind.PcVaultMismatch -> {
                                stage = PcLinkStage.Overview
                                error = PcLinkCopy.errorMessage(it)
                            }
                            else -> {
                                if ((it as? PcLinkException)?.kind == PcLinkErrorKind.StaleAuthority) {
                                    stage = PcLinkStage.Overview
                                } else {
                                    stage = current.copy(replacing = false)
                                }
                                error = PcLinkCopy.errorMessage(it)
                            }
                        }
                    },
                )
            }
        }
    }

    fun forget(remote: Boolean) {
        val record = when (val loaded = link) {
            is PcLinkLoad.Linked -> loaded.record
            else -> null
        } ?: return
        forgetRecord(record, remote)
    }

    fun forgetBroken() {
        if (link !is PcLinkLoad.Broken || forgetting) return
        forgetting = true
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.forgetBroken() }
            val loaded = runCatching { controller.load() }.getOrNull()
            scheduler.runOnMain {
                forgetting = false
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = { outcome ->
                        link = if (outcome.localRemoved) PcLinkLoad.None else loaded
                        stage = PcLinkStage.Overview
                        if (!outcome.localRemoved) error = PcLinkCopy.FORGET_INCOMPLETE
                    },
                    onFailure = {
                        stage = PcLinkStage.Overview
                        error = PcLinkCopy.errorMessage(it)
                    },
                )
            }
        }
    }

    private fun forgetRecord(record: PcLinkRecord, remote: Boolean) {
        if (forgetting) return
        forgetting = true
        clearMessages()
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching { controller.forget(record, remote) }
            val loaded = runCatching { controller.load() }.getOrNull()
            scheduler.runOnMain {
                forgetting = false
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = { outcome ->
                        link = if (outcome.localRemoved) PcLinkLoad.None else loaded
                        stage = PcLinkStage.Overview
                        when {
                            !outcome.localRemoved -> error = PcLinkCopy.FORGET_INCOMPLETE
                            outcome.remoteConfirmed -> notice = PcLinkCopy.FORGOT_REMOTE
                            outcome.remoteAttempted -> notice = PcLinkCopy.FORGOT_REMOTE_UNCONFIRMED
                            else -> notice = PcLinkCopy.FORGOT_LOCAL
                        }
                    },
                    onFailure = {
                        stage = PcLinkStage.Overview
                        error = PcLinkCopy.errorMessage(it)
                    },
                )
            }
        }
    }

    fun updateEndpoint(host: String, port: String) {
        val record = (link as? PcLinkLoad.Linked)?.record ?: return
        clearMessages()
        val expected = generation
        scheduler.runInBackground {
            val result = runCatching {
                controller.updateEndpoint(record, PcEndpointPolicy.parse(host, port))
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                result.fold(
                    onSuccess = {
                        link = PcLinkLoad.Linked(it)
                        stage = PcLinkStage.Overview
                        notice = PcLinkCopy.ADDRESS_SAVED
                    },
                    onFailure = { error = PcLinkCopy.errorMessage(it) },
                )
            }
        }
    }

    fun back(): Boolean {
        if (stage == PcLinkStage.Overview || stage == PcLinkStage.Loading) return false
        when (val current = stage) {
            is PcLinkStage.Endpoint -> {
                stage = PcLinkStage.Overview
                clearMessages()
            }
            is PcLinkStage.Waiting -> cancelPairing()
            is PcLinkStage.PendingCommit -> {
                stage = PcLinkStage.Overview
                clearMessages()
            }
            PcLinkStage.Retrieving -> cancelRetrieval()
            is PcLinkStage.CandidatePassword -> {
                controller.discardCandidate(current.candidate)
                stage = PcLinkStage.Overview
                clearMessages()
            }
            is PcLinkStage.Review -> {
                controller.discardCandidate(current.candidate)
                stage = PcLinkStage.Overview
                clearMessages()
            }
            else -> stage = PcLinkStage.Overview
        }
        return true
    }

    fun consumeFirstImportComplete(): Boolean {
        val value = firstImportComplete
        firstImportComplete = false
        return value
    }

    fun leave() {
        if (closed) return
        generation += 1
        pollHandle?.invoke()
        pollHandle = null
        pairingAttempt?.let { attempt ->
            pairingAttempt = null
            controller.cancelPairing(attempt)
        }
        retrievalControl?.cancel()
        retrievalControl = null
        (stage as? PcLinkStage.CandidatePassword)?.let { controller.discardCandidate(it.candidate) }
        (stage as? PcLinkStage.Review)?.let { controller.discardCandidate(it.candidate) }
        stage = PcLinkStage.Overview
        clearMessages()
    }

    private fun invalidated() {
        generation += 1
        pollHandle?.invoke()
        pollHandle = null
        pairingAttempt?.let { attempt ->
            pairingAttempt = null
            scheduler.runInBackground { controller.cancelPairing(attempt) }
        }
        retrievalControl?.cancel()
        retrievalControl = null
        (stage as? PcLinkStage.CandidatePassword)?.let { controller.discardCandidate(it.candidate) }
        (stage as? PcLinkStage.Review)?.let { controller.discardCandidate(it.candidate) }
        stage = PcLinkStage.Overview
        clearMessages()
        reload()
    }

    private fun clearMessages() {
        error = null
        notice = null
        passwordError = null
    }

    override fun onCleared() {
        release()
    }

    fun release() {
        if (closed) return
        closed = true
        generation += 1
        removeLockListener()
        pollHandle?.invoke()
        pollHandle = null
        pairingAttempt?.let { controller.cancelPairing(it) }
        pairingAttempt = null
        retrievalControl?.cancel()
        retrievalControl = null
        (stage as? PcLinkStage.CandidatePassword)?.let { controller.discardCandidate(it.candidate) }
        (stage as? PcLinkStage.Review)?.let { controller.discardCandidate(it.candidate) }
        scheduler.shutdown()
    }

    private sealed interface CheckResult {
        data class Refresh(val authentication: app.usesesame.android.pclink.PcCandidateAuthentication) : CheckResult

        data class FirstImported(val imported: ImportedVault, val unlockFailure: Exception?) : CheckResult

        data class Failed(val failure: Throwable) : CheckResult
    }

    private companion object {
        const val POLL_INTERVAL_MS = 1_000L
    }
}

private fun String.withScope(scope: String?): String =
    if (scope.isNullOrBlank() || contains('%')) this else "$this%$scope"
