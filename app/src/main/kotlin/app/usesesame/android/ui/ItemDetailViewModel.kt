package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultSessionHandle

const val REVEAL_VISIBLE_MS: Long = 30_000
const val CODE_REFRESH_MS: Long = 1_000

sealed interface DetailContent {
    data object Loading : DetailContent

    class Loaded(val detail: ItemDetail, val layout: DetailLayout) : DetailContent

    class Failed(val kind: VaultErrorKind) : DetailContent
}

class RevealedValue(internal val bytes: ByteArray) {
    var text: String? = String(bytes, Charsets.UTF_8)
        private set

    internal fun wipe() {
        bytes.fill(0)
        text = null
    }
}

class PresencePrompt(
    val label: String,
    val busy: Boolean = false,
    val error: VaultErrorKind? = null,
)

enum class SecretUse { Reveal, Copy }

private class PendingSecret(val key: String, val label: String, val use: SecretUse)

class ItemDetailViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val clipboard: SensitiveClipboard,
    private val itemId: String,
    private val kind: ItemKind,
) : ViewModel() {
    var content by mutableStateOf<DetailContent>(DetailContent.Loading)
        private set
    var prompt by mutableStateOf<PresencePrompt?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set
    var code by mutableStateOf<CurrentCode?>(null)
        private set
    var codeUnavailable by mutableStateOf(false)
        private set
    val revealed = mutableStateMapOf<String, RevealedValue>()
    val tagInput = TextFieldState()
    var tagError by mutableStateOf<String?>(null)
        private set
    var confirmingDelete by mutableStateOf(false)
        private set
    var deleted by mutableStateOf(false)
        private set
    var working by mutableStateOf(false)
        private set

    private var generation = 0
    private var closed = false
    private var shown = false
    private var pending: PendingSecret? = null
    private var cancelTick: (() -> Unit)? = null
    private val hideTimers = mutableMapOf<String, () -> Unit>()
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { clear() } }

    fun open() {
        if (closed || content !is DetailContent.Loading) return
        load()
    }

    fun refresh() { if (!closed) load() }

    private fun load() {
        val expected = generation
        scheduler.runInBackground {
            val loaded = try {
                sessions.withSession { it.itemDetail(itemId) }
            } catch (error: VaultException) {
                if (error.kind == VaultErrorKind.Locked) return@runInBackground
                scheduler.runOnMain {
                    if (expected == generation && !closed) content = DetailContent.Failed(error.kind)
                }
                return@runInBackground
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                content = DetailContent.Loaded(loaded, DetailLayouts.of(loaded))
                if (shown) startTicking()
            }
        }
    }

    fun toggleFavourite() {
        val detail = loadedDetail() ?: return
        write { it.setFavourite(detail.id, !detail.favourite) }
    }

    fun addTag() {
        val detail = loadedDetail() ?: return
        val tag = tagInput.text.toString().trim()
        if (tag.isEmpty()) {
            tagError = Copy.validationMessage(ValidationReason.Required, "tag", Copy.ADD_TAG)
            return
        }
        write(onSuccess = { tagInput.clearText() }) { it.addTag(detail.id, tag) }
    }

    fun removeTag(tag: String) {
        val detail = loadedDetail() ?: return
        write { it.removeTag(detail.id, tag) }
    }

    fun requestDelete() {
        if (loadedDetail() != null && !working) confirmingDelete = true
    }

    fun cancelDelete() {
        if (!working) confirmingDelete = false
    }

    fun delete() {
        val detail = loadedDetail() ?: return
        write(onSuccess = { deleted = true }) { it.deleteItem(detail.id, detail.revision) }
    }

    private fun loadedDetail(): ItemDetail? = (content as? DetailContent.Loaded)?.detail

    private fun write(onSuccess: () -> Unit = {}, work: (VaultSessionHandle) -> Unit) {
        if (closed || working) return
        working = true
        failure = null
        tagError = null
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession(block = work))
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                working = false
                outcome.fold(
                    onSuccess = {
                        onSuccess()
                        if (!deleted) load()
                    },
                    onFailure = { writeRefused(it as? VaultException) },
                )
            }
        }
    }

    private fun writeRefused(error: VaultException?) {
        confirmingDelete = false
        when (error?.kind) {
            VaultErrorKind.Locked -> Unit
            VaultErrorKind.Validation -> {
                val reason = error.reason ?: ValidationReason.Invalid
                tagError = Copy.validationMessage(reason, error.fieldKey.orEmpty(), Copy.ADD_TAG)
            }
            VaultErrorKind.RevisionConflict -> {
                failure = VaultErrorKind.RevisionConflict
                load()
            }
            VaultErrorKind.ItemNotFound -> content = DetailContent.Failed(VaultErrorKind.ItemNotFound)
            else -> failure = error?.kind ?: VaultErrorKind.Internal
        }
    }

    fun onShown() {
        shown = true
        startTicking()
    }

    fun onLeft() {
        shown = false
        stopTicking()
        hideAll()
        notice = null
    }

    fun reveal(key: String, label: String) = fetch(PendingSecret(key, label, SecretUse.Reveal))

    fun copy(key: String, label: String) = fetch(PendingSecret(key, label, SecretUse.Copy))

    fun copyText(label: String, text: String) {
        clipboard.copy(text)
        notice = Copy.copied(label)
    }

    fun copyCode() {
        val current = code ?: return
        copyText(Copy.VERIFICATION_CODE, current.code)
    }

    fun hide(key: String) {
        hideTimers.remove(key)?.invoke()
        revealed.remove(key)?.wipe()
    }

    fun hideAll() {
        hideTimers.values.forEach { it() }
        hideTimers.clear()
        revealed.values.forEach { it.wipe() }
        revealed.clear()
    }

    fun dismissPrompt() {
        prompt = null
        pending = null
    }

    fun submitPresence(password: ByteArray) {
        val waiting = pending
        val current = prompt
        if (closed || waiting == null || current == null || current.busy) {
            password.fill(0)
            return
        }
        prompt = PresencePrompt(waiting.label, busy = true)
        val expected = generation
        scheduler.runInBackground {
            val refusal = try {
                sessions.withSession { it.grantPresence(password) }
                null
            } catch (error: VaultException) {
                error.kind
            } finally {
                password.fill(0)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                when (refusal) {
                    null -> {
                        prompt = null
                        pending = null
                        fetch(waiting)
                    }
                    VaultErrorKind.Locked -> clear()
                    else -> prompt = PresencePrompt(waiting.label, error = refusal)
                }
            }
        }
    }

    private fun fetch(request: PendingSecret) {
        if (closed) return
        failure = null
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession { it.revealField(itemId, kind, request.key) })
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) {
                    outcome.getOrNull()?.fill(0)
                    return@runOnMain
                }
                outcome.fold(
                    onSuccess = { deliver(request, it) },
                    onFailure = { refuse(request, (it as? VaultException)?.kind ?: VaultErrorKind.Internal) },
                )
            }
        }
    }

    private fun deliver(request: PendingSecret, bytes: ByteArray) {
        when (request.use) {
            SecretUse.Reveal -> {
                hide(request.key)
                revealed[request.key] = RevealedValue(bytes)
                hideTimers[request.key] = scheduler.postDelayed(REVEAL_VISIBLE_MS) { hide(request.key) }
            }
            SecretUse.Copy -> {
                try {
                    clipboard.copy(String(bytes, Charsets.UTF_8))
                } finally {
                    bytes.fill(0)
                }
                notice = Copy.copied(request.label)
                recordUse()
            }
        }
    }

    private fun recordUse() {
        scheduler.runInBackground {
            runCatching { sessions.withSession { it.recordItemUse(itemId) } }
        }
    }

    private fun refuse(request: PendingSecret, kind: VaultErrorKind) {
        when (kind) {
            VaultErrorKind.PresenceRequired -> {
                pending = request
                prompt = PresencePrompt(request.label)
            }
            VaultErrorKind.Locked -> clear()
            else -> failure = kind
        }
    }

    private fun startTicking() {
        if (closed || cancelTick != null) return
        val loaded = content as? DetailContent.Loaded ?: return
        if (!loaded.detail.hasTotp) return
        refreshCode()
        scheduleTick()
    }

    private fun scheduleTick() {
        cancelTick = scheduler.postDelayed(CODE_REFRESH_MS) {
            cancelTick = null
            if (shown && !closed) {
                refreshCode()
                scheduleTick()
            }
        }
    }

    private fun stopTicking() {
        cancelTick?.invoke()
        cancelTick = null
    }

    private fun refreshCode() {
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession(touch = false) { it.currentCode(itemId) })
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = {
                        code = it
                        codeUnavailable = false
                    },
                    onFailure = {
                        code = null
                        codeUnavailable = (it as? VaultException)?.kind == VaultErrorKind.CodeUnavailable
                    },
                )
            }
        }
    }

    private fun clear() {
        generation += 1
        stopTicking()
        hideAll()
        pending = null
        prompt = null
        notice = null
        failure = null
        code = null
        codeUnavailable = false
        tagInput.clearText()
        tagError = null
        confirmingDelete = false
        working = false
        content = DetailContent.Loading
    }

    override fun onCleared() = release()

    fun release() {
        closed = true
        removeLockListener()
        clear()
        scheduler.shutdown()
    }
}
