package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.OutputStream

class AttachmentViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val documentId: String,
    revision: UInt,
) {
    var revision by mutableStateOf(revision)
        private set
    var attachments by mutableStateOf<List<DocumentAttachment>>(emptyList())
        private set
    var error by mutableStateOf<VaultErrorKind?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var prompt by mutableStateOf<DocumentAttachment?>(null)
        private set
    var export by mutableStateOf<DocumentAttachment?>(null)
        private set
    private val sessionEpoch = sessions.currentEpoch()
    @Volatile private var generation = 0
    @Volatile private var closed = false
    private val passwordLock = Any()
    private var pendingPassword: ByteArray? = null
    private val removeLockListener = sessions.addLockListener {
        wipePendingPassword()
        scheduler.runOnMain { clear() }
    }

    private fun wipePendingPassword() = synchronized(passwordLock) {
        pendingPassword?.fill(0)
        pendingPassword = null
    }

    fun load() = run({ session -> session.documentAttachments(documentId) }) { attachments = it }

    private fun <T> run(work: (app.usesesame.android.vault.VaultSessionHandle) -> T, done: (T) -> Unit = {}) {
        if (closed || busy || sessions.currentEpoch() != sessionEpoch) return
        busy = true
        error = null
        val expected = generation
        val epoch = sessionEpoch
        scheduler.runInBackground {
            val result = try {
                Result.success(sessions.withSession { session ->
                    if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                    work(session)
                })
            } catch (e: Exception) {
                wipePendingPassword()
                Result.failure(e)
            }
            scheduler.runOnMain {
                if (closed || generation != expected || sessions.currentEpoch() != epoch) return@runOnMain
                busy = false
                result.fold(onSuccess = { value ->
                    done(value)
                }, onFailure = { error = (it as? VaultException)?.kind ?: VaultErrorKind.Internal })
            }
        }
    }

    fun add(filename: String, contentType: String, read: () -> ByteArray) {
        if (closed || busy || sessions.currentEpoch() != sessionEpoch) return
        busy = true
        error = null
        val expected = generation
        val epoch = sessionEpoch
        val currentRevision = revision
        scheduler.runInBackground {
            val result = try {
                val bytes = read()
                try {
                    if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                    sessions.withSession {
                        if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                        it.addDocumentAttachment(documentId, currentRevision, filename, contentType, bytes)
                    }
                    Result.success(Unit)
                } finally { bytes.fill(0) }
            } catch (e: Exception) { Result.failure(e) }
            scheduler.runOnMain {
                if (closed || generation != expected || sessions.currentEpoch() != epoch) return@runOnMain
                busy = false
                result.fold(onSuccess = { refresh() }, onFailure = { error = (it as? VaultException)?.kind ?: VaultErrorKind.StorageFailed })
            }
        }
    }

    fun remove(attachment: DocumentAttachment) {
        val currentRevision = revision
        run({ it.removeDocumentAttachment(documentId, attachment.id, currentRevision) }) { refresh() }
    }

    fun refresh() {
        run({ it.itemDetail(documentId) }) { detail -> revision = detail.revision; load() }
    }

    fun requestExport(attachment: DocumentAttachment) { if (!busy && !closed && sessions.currentEpoch() == sessionEpoch) prompt = attachment }
    fun cancelPrompt() { if (!busy) prompt = null }
    fun grant(password: ByteArray) {
        val selected = prompt
        if (selected == null || busy || closed || sessions.currentEpoch() != sessionEpoch) { password.fill(0); return }
        val epoch = sessionEpoch
        synchronized(passwordLock) {
            pendingPassword = password
        }
        if (sessions.currentEpoch() != epoch) {
            wipePendingPassword()
            return
        }
        run({ session -> try { session.grantPresence(password) } finally { wipePendingPassword() } }) {
            prompt = null
            export = selected
        }
    }
    fun cancelExport() { export = null }
    fun save(open: () -> OutputStream?) {
        val selected = export ?: return
        if (closed || busy || sessions.currentEpoch() != sessionEpoch) return
        export = null
        busy = true
        error = null
        val expected = generation
        val epoch = sessionEpoch
        val currentRevision = revision
        scheduler.runInBackground {
            val result = try {
                val bytes = sessions.withSession { session ->
                    if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                    session.readDocumentAttachment(documentId, selected.id, currentRevision)
                }
                try {
                    if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                    val stream = open() ?: throw VaultException(VaultErrorKind.StorageFailed)
                    stream.use {
                        var offset = 0
                        while (offset < bytes.size) {
                            val length = minOf(64 * 1024, bytes.size - offset)
                            sessions.withSession { _ ->
                                if (sessions.currentEpoch() != epoch || generation != expected || closed) throw VaultException(VaultErrorKind.Locked)
                                stream.write(bytes, offset, length)
                            }
                            offset += length
                        }
                    }
                } finally { bytes.fill(0) }
                Result.success(Unit)
            } catch (e: Exception) { Result.failure(e) }
            scheduler.runOnMain {
                if (closed || generation != expected || sessions.currentEpoch() != epoch) return@runOnMain
                busy = false
                result.onFailure { error = (it as? VaultException)?.kind ?: VaultErrorKind.StorageFailed }
            }
        }
    }

    private fun clear() {
        generation++
        wipePendingPassword()
        attachments = emptyList()
        prompt = null
        export = null
        error = null
        busy = false
    }
    fun release() { closed = true; removeLockListener(); clear(); scheduler.shutdown() }
}
