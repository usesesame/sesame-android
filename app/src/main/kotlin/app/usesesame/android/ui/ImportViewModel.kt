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

class PickedExport(
    val name: () -> String,
    val read: () -> ByteArray,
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
    "json" -> arrayOf("application/json", "text/json", "text/plain", "application/octet-stream")
    else -> arrayOf("text/plain", "application/octet-stream")
}

sealed interface ImportStage {
    data object Choose : ImportStage

    data object Reading : ImportStage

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

    private var generation = 0
    private var closed = false
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset(cancel = false) } }

    val selected: ImportFormat?
        get() = formats.firstOrNull { it.id == selectedId }

    val authenticator: Boolean
        get() = selected?.authenticator == true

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
        scheduler.runInBackground {
            var fileName = ""
            val outcome = try {
                fileName = file.name()
                val content = file.read()
                try {
                    Result.success(sessions.withSession { it.previewImport(format.id, content) })
                } finally {
                    content.fill(0)
                }
            } catch (failure: VaultException) {
                Result.failure(failure)
            } catch (failure: Exception) {
                Result.failure(VaultException(VaultErrorKind.Internal, failure))
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { stage = ImportStage.Review(it, fileName) },
                    onFailure = { fail(it) },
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
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession { it.commitImport(review.preview.token, skip) })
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
        val review = stage as? ImportStage.Review ?: return
        if (review.adding) return
        reset(cancel = true)
    }

    fun leave(): Boolean {
        if (committing) return false
        reset(cancel = stage != ImportStage.Choose)
        return true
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
        generation += 1
        if (cancel) cancelPending()
        stage = ImportStage.Choose
        error = null
        skipExactDuplicates = true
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
        generation += 1
        removeLockListener()
        stage = ImportStage.Choose
        cancelNow()
        scheduler.shutdown()
    }
}
