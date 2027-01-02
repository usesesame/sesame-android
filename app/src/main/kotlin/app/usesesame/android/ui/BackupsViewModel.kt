package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

sealed interface BackupSource {
    class File(val name: String, val file: PickedExport) : BackupSource

    class Safety(val copy: SafetyCopy) : BackupSource
}

sealed interface BackupsStage {
    data object Overview : BackupsStage

    data object Opening : BackupsStage

    class Password(val source: BackupSource, val checking: Boolean = false) : BackupsStage

    class Review(val inspection: BackupInspection, val replacing: Boolean = false) : BackupsStage
}

class BackupsViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    var status by mutableStateOf<BackupStatus?>(null)
        private set
    var safetyCopies by mutableStateOf<List<SafetyCopy>?>(null)
        private set
    var stage by mutableStateOf<BackupsStage>(BackupsStage.Overview)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var deleteCandidate by mutableStateOf<SafetyCopy?>(null)
        private set
    var deleting by mutableStateOf(false)
        private set
    var passwordError by mutableStateOf<String?>(null)
        private set

    private var generation = 0
    private var closed = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset(cancel = false) } }

    val idle: Boolean
        get() = stage == BackupsStage.Overview && !saving && !deleting

    fun open() {
        if (closed) return
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(
                    sessions.withSession(touch = false) { it.backupStatus() to it.safetyCopies() },
                )
            } catch (failure: VaultException) {
                Result.failure(failure)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { (loadedStatus, copies) ->
                        status = loadedStatus
                        safetyCopies = copies
                    },
                    onFailure = { fail(it) },
                )
            }
        }
    }

    fun saveBackup(write: (ByteArray) -> Unit) {
        if (closed || !idle) return
        saving = true
        error = null
        notice = null
        val expected = generation
        scheduler.runInBackground {
            var bytes: ByteArray? = null
            val outcome = try {
                val exported = sessions.withSession { it.exportBackup() }
                bytes = exported
                if (runCatching { write(exported) }.isSuccess) Result.success(Unit) else Result.failure(WriteFailed())
            } catch (failure: VaultException) {
                Result.failure(failure)
            } finally {
                bytes?.fill(0)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                saving = false
                outcome.fold(
                    onSuccess = { notice = BackupCopy.SAVED },
                    onFailure = {
                        if (it is WriteFailed) error = BackupCopy.SAVE_FAILED else fail(it)
                    },
                )
            }
        }
    }

    fun chooseBackup(file: PickedExport) {
        if (closed || !idle) return
        stage = BackupsStage.Opening
        clearMessages()
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(file.name())
            } catch (failure: Exception) {
                Result.failure(failure)
            }
            scheduler.runOnMain {
                if (expected != generation || closed || stage != BackupsStage.Opening) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = BackupsStage.Password(BackupSource.File(it, file)) },
                    onFailure = { fail(it) },
                )
            }
        }
    }

    fun restoreSafetyCopy(copy: SafetyCopy) {
        if (closed || !idle || deleteCandidate != null) return
        clearMessages()
        stage = BackupsStage.Password(BackupSource.Safety(copy))
    }

    fun check(password: ByteArray) {
        val current = stage as? BackupsStage.Password
        if (closed || current == null || current.checking) {
            password.fill(0)
            return
        }
        stage = BackupsStage.Password(current.source, checking = true)
        passwordError = null
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(inspect(current.source, password))
            } catch (failure: VaultException) {
                Result.failure(failure)
            } catch (failure: Exception) {
                Result.failure(VaultException(VaultErrorKind.Internal, failure))
            } finally {
                password.fill(0)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = BackupsStage.Review(it) },
                    onFailure = { checkFailed(current, it) },
                )
            }
        }
    }

    private fun inspect(source: BackupSource, password: ByteArray): BackupInspection = when (source) {
        is BackupSource.File -> {
            val content = source.file.read { false }
            try {
                sessions.withSession { it.inspectBackup(content, password) }
            } finally {
                content.fill(0)
            }
        }
        is BackupSource.Safety -> sessions.withSession { it.inspectSafetyCopy(source.copy.name, password) }
    }

    private fun checkFailed(current: BackupsStage.Password, failure: Throwable) {
        val kind = (failure as? VaultException)?.kind
        if (kind == VaultErrorKind.BackupWrongSecret) {
            passwordError = BackupCopy.errorMessage(failure)
            stage = BackupsStage.Password(current.source)
            return
        }
        if (kind == VaultErrorKind.SafetyCopyNotFound) refreshSafetyCopies()
        fail(failure)
    }

    fun replace() {
        val review = stage as? BackupsStage.Review ?: return
        if (closed || review.replacing) return
        stage = BackupsStage.Review(review.inspection, replacing = true)
        error = null
        val expected = generation
        val token = review.inspection.token
        val confirmed = review.inspection.case
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession { it.replaceFromBackup(token, confirmed) })
            } catch (failure: VaultException) {
                Result.failure(failure)
            }
            if (outcome.isSuccess) scheduler.runOnMain { sessions.lock() }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.onFailure {
                    fail(it)
                    cancelPending()
                }
            }
        }
    }

    fun requestDelete(copy: SafetyCopy) {
        if (closed || !idle || deleteCandidate != null) return
        clearMessages()
        deleteCandidate = copy
    }

    fun keepSafetyCopy() {
        if (!deleting) deleteCandidate = null
    }

    fun confirmDelete() {
        val candidate = deleteCandidate
        if (closed || candidate == null || deleting) return
        deleting = true
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(
                    sessions.withSession {
                        it.deleteSafetyCopy(candidate.name)
                        it.safetyCopies()
                    },
                )
            } catch (failure: VaultException) {
                Result.failure(failure)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                deleting = false
                deleteCandidate = null
                outcome.fold(
                    onSuccess = { safetyCopies = it },
                    onFailure = {
                        if ((it as? VaultException)?.kind == VaultErrorKind.SafetyCopyNotFound) {
                            refreshSafetyCopies()
                        }
                        fail(it)
                    },
                )
            }
        }
    }

    fun back(): Boolean {
        if (deleting || saving) return true
        deleteCandidate?.let {
            deleteCandidate = null
            return true
        }
        return when (val current = stage) {
            BackupsStage.Overview -> false
            BackupsStage.Opening -> true
            is BackupsStage.Password -> {
                if (!current.checking) returnToOverview(cancel = false)
                true
            }
            is BackupsStage.Review -> {
                if (!current.replacing) returnToOverview(cancel = true)
                true
            }
        }
    }

    fun cancelReview() {
        val current = stage as? BackupsStage.Review ?: return
        if (!current.replacing) returnToOverview(cancel = true)
    }

    private fun returnToOverview(cancel: Boolean) {
        if (cancel) cancelPending()
        stage = BackupsStage.Overview
        clearMessages()
    }

    fun leave() = reset(cancel = stage is BackupsStage.Review)

    private fun refreshSafetyCopies() {
        val expected = generation
        scheduler.runInBackground {
            val copies = try {
                sessions.withSession(touch = false) { it.safetyCopies() }
            } catch (_: VaultException) {
                return@runInBackground
            }
            scheduler.runOnMain {
                if (expected == generation && !closed) safetyCopies = copies
            }
        }
    }

    private fun fail(failure: Throwable) {
        if ((failure as? VaultException)?.kind == VaultErrorKind.Locked) {
            reset(cancel = false)
            return
        }
        saving = false
        stage = BackupsStage.Overview
        error = BackupCopy.errorMessage(failure)
    }

    private fun clearMessages() {
        error = null
        notice = null
        passwordError = null
    }

    private fun reset(cancel: Boolean) {
        generation += 1
        if (cancel) cancelPending()
        stage = BackupsStage.Overview
        clearMessages()
        saving = false
        deleting = false
        deleteCandidate = null
        status = null
        safetyCopies = null
    }

    private fun cancelPending() {
        scheduler.runInBackground { cancelNow() }
    }

    private fun cancelNow() {
        try {
            sessions.withSession(touch = false) { it.cancelReplace() }
        } catch (_: VaultException) {
        }
    }

    override fun onCleared() = release()

    fun release() {
        if (closed) return
        closed = true
        generation += 1
        removeLockListener()
        stage = BackupsStage.Overview
        status = null
        safetyCopies = null
        cancelNow()
        scheduler.shutdown()
    }

    private class WriteFailed : Exception()
}
