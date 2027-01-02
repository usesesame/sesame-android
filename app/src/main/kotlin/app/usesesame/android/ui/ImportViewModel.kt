package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ImportFormat
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultSessionHandle

class PickedExport(
    val name: () -> String,
    val read: (stopped: () -> Boolean) -> ByteArray,
)

fun pickerTypes(extension: String): Array<String> = when (extension) {
    "csv" -> arrayOf(
        "text/csv",
        "text/comma-separated-values",
        "application/csv",
        "application/vnd.ms-excel",
        "text/plain",
        "application/octet-stream",
    )
    "kdbx" -> arrayOf("*/*")
    "json" -> arrayOf("application/json", "text/json", "text/plain", "application/octet-stream")
    else -> arrayOf("text/plain", "application/octet-stream")
}

sealed interface ImportStage {
    data object Choose : ImportStage

    data object Reading : ImportStage

    class Password(
        val file: PickedExport,
        val fileName: String,
        val checking: Boolean = false,
    ) : ImportStage

    class Review(
        val preview: ImportPreview,
        val fileName: String,
        val adding: Boolean = false,
    ) : ImportStage

    class Done(val result: ImportResult) : ImportStage
}

class ImportViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    var formats by mutableStateOf<List<ImportFormat>>(emptyList())
        private set
    var selectedId by mutableStateOf(ImportCopy.DEFAULT_FORMAT_ID)
        private set
    var stage by mutableStateOf<ImportStage>(ImportStage.Choose)
        private set
    var skipExactDuplicates by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    @Volatile
    private var generation = 0
    private var closed = false
    private var sessionEpoch = 0L
    private var databasePassword: ByteArray? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset(cancel = false) } }

    val selected: ImportFormat?
        get() = formats.firstOrNull { it.id == selectedId }

    val authenticator: Boolean
        get() = selected?.authenticator == true

    val fromDatabase: Boolean
        get() = selectedId == ImportCopy.KEEPASS_DATABASE_ID

    val committing: Boolean
        get() = (stage as? ImportStage.Review)?.adding == true

    fun open() {
        if (closed || formats.isNotEmpty()) return
        val expected = generation
        scheduler.runInBackground {
            val listed = try {
                sessions.withSession(touch = false) { it.importFormats() }
            } catch (failure: VaultException) {
                if (failure.kind == VaultErrorKind.Locked) return@runInBackground
                scheduler.runOnMain {
                    if (expected == generation && !closed) error = ImportCopy.errorMessage(failure)
                }
                return@runInBackground
            }
            scheduler.runOnMain {
                if (!closed && formats.isEmpty()) {
                    formats = listed
                    if (listed.none { it.id == selectedId }) selectedId = listed.firstOrNull()?.id.orEmpty()
                }
            }
        }
    }

    fun selectFormat(id: String) {
        if (stage != ImportStage.Choose || formats.none { it.id == id }) return
        selectedId = id
        error = null
    }

    fun chooseSkipExactDuplicates(value: Boolean) {
        val review = stage as? ImportStage.Review ?: return
        if (!review.adding) skipExactDuplicates = value
    }

    fun chooseFile(file: PickedExport) {
        if (closed || stage != ImportStage.Choose) return
        val format = selected ?: return
        stage = ImportStage.Reading
        error = null
        val expected = ++generation
        val epoch = sessions.currentEpoch()
        sessionEpoch = epoch
        scheduler.runInBackground {
            val outcome = reading {
                val fileName = file.name()
                if (fromDatabase) {
                    ImportStage.Password(file, fileName)
                } else {
                    val preview = preview(file, epoch, expected) { vault, content ->
                        vault.previewImport(format.id, content)
                    }
                    ImportStage.Review(preview, fileName)
                }
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = it },
                    onFailure = { fail(it) },
                )
            }
        }
    }

    fun openDatabase(password: ByteArray) {
        val current = stage as? ImportStage.Password
        if (closed || current == null || current.checking) {
            password.fill(0)
            return
        }
        if (password.isEmpty()) {
            error = ImportCopy.DATABASE_PASSWORD_MISSING
            return
        }
        stage = ImportStage.Password(current.file, current.fileName, checking = true)
        error = null
        val expected = ++generation
        val epoch = sessionEpoch
        databasePassword = password
        scheduler.runInBackground {
            val outcome = try {
                reading {
                    preview(current.file, epoch, expected) { vault, content ->
                        vault.previewKeepassImport(content, password)
                    }
                }
            } finally {
                password.fill(0)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = ImportStage.Review(it, current.fileName) },
                    onFailure = { openFailed(current, it) },
                )
            }
        }
    }

    fun confirm() {
        val review = stage as? ImportStage.Review ?: return
        if (closed || review.adding) return
        stage = ImportStage.Review(review.preview, review.fileName, adding = true)
        error = null
        val skip = skipExactDuplicates
        val expected = ++generation
        val epoch = sessionEpoch
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSessionAtEpoch(epoch) { it.commitImport(review.preview.token, skip) })
            } catch (failure: VaultException) {
                Result.failure(failure)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = ImportStage.Done(it) },
                    onFailure = { fail(it) },
                )
            }
        }
    }

    fun chooseAnother() {
        when (val current = stage) {
            is ImportStage.Review -> if (!current.adding) reset(cancel = true)
            is ImportStage.Password -> if (!current.checking) reset(cancel = false)
            else -> Unit
        }
    }

    fun leave(): Boolean {
        if (committing) return false
        reset(cancel = stage != ImportStage.Choose)
        return true
    }

    fun onLeft() {
        if (committing || stage == ImportStage.Choose || stage is ImportStage.Done) return
        reset(cancel = true)
        error = ImportCopy.LEFT
    }

    private fun <T> reading(step: () -> T): Result<T> = try {
        Result.success(step())
    } catch (failure: VaultException) {
        Result.failure(failure)
    } catch (failure: Exception) {
        Result.failure(VaultException(VaultErrorKind.Internal, failure))
    }

    private fun preview(
        file: PickedExport,
        epoch: Long,
        expected: Int,
        ask: (VaultSessionHandle, ByteArray) -> ImportPreview,
    ): ImportPreview {
        val stopped = { expected != generation }
        val vault = sessions.sessionAtEpoch(epoch)
        val content = file.read(stopped)
        return try {
            if (stopped()) throw VaultException(VaultErrorKind.ImportStale)
            val preview = ask(vault, content)
            if (stopped()) vault.cancelImport()
            preview
        } finally {
            content.fill(0)
        }
    }

    private fun openFailed(current: ImportStage.Password, failure: Throwable) {
        if ((failure as? VaultException)?.kind != VaultErrorKind.KeepassWrongPassword) {
            fail(failure)
            return
        }
        stage = current
        error = ImportCopy.errorMessage(failure)
    }

    private fun fail(failure: Throwable) {
        if ((failure as? VaultException)?.kind == VaultErrorKind.Locked) {
            reset(cancel = false)
            return
        }
        stage = ImportStage.Choose
        error = ImportCopy.errorMessage(failure)
    }

    private fun reset(cancel: Boolean) {
        stopReading()
        if (cancel) cancelPending()
        stage = ImportStage.Choose
        error = null
        skipExactDuplicates = true
    }

    private fun stopReading() {
        generation += 1
        databasePassword?.fill(0)
        databasePassword = null
    }

    private fun cancelPending() {
        scheduler.runInBackground { cancelNow() }
    }

    private fun cancelNow() {
        try {
            sessions.withSession(touch = false) { it.cancelImport() }
        } catch (_: VaultException) {
        }
    }

    override fun onCleared() = release()

    fun release() {
        if (closed) return
        closed = true
        stopReading()
        removeLockListener()
        stage = ImportStage.Choose
        cancelNow()
        scheduler.shutdown()
    }
}
