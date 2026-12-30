package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultSessionHandle

enum class CopyChoice { Username, Email, Password, Code }

class CopyMenu(val itemId: String, val choices: List<CopyChoice>)

private fun ItemDetail.filledField(key: String): String? =
    fields.firstOrNull { it.key == key }?.value?.takeIf { it.isNotEmpty() }

private fun copyChoices(detail: ItemDetail): List<CopyChoice> = buildList {
    when {
        detail.filledField("username") != null -> add(CopyChoice.Username)
        detail.filledField("email") != null -> add(CopyChoice.Email)
    }
    if (detail.secrets.any { it.key == PASSWORD_SLOT && it.filled }) add(CopyChoice.Password)
    if (detail.hasTotp) add(CopyChoice.Code)
}

class QuickCopyViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val clipboard: SensitiveClipboard,
) : ViewModel() {
    private class Request(val itemId: String, val choice: CopyChoice) {
        val label = Copy.copyChoice(choice)
    }

    var menu by mutableStateOf<CopyMenu?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var prompt by mutableStateOf<PresencePrompt?>(null)
        private set

    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set

    private var generation = 0
    private var pending: Request? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { clear() } }

    fun hold(item: ItemSummary) {
        if (item.kind != ItemKind.Login) return
        inVault({ copyChoices(it.itemDetail(item.id)) }) { result ->
            val choices = result.getOrNull().orEmpty()
            menu = if (choices.isEmpty()) null else CopyMenu(item.id, choices)
        }
    }

    fun closeMenu() {
        menu = null
    }

    fun copy(choice: CopyChoice) {
        val itemId = menu?.itemId ?: return
        menu = null
        copy(Request(itemId, choice))
    }

    private fun copy(request: Request) {
        notice = null
        failure = null
        inVault({ read(it, request) }) { result ->
            result.fold(
                onSuccess = { bytes ->
                    try {
                        clipboard.copy(String(bytes, Charsets.UTF_8))
                    } finally {
                        bytes.fill(0)
                    }
                    notice = Copy.copied(request.label)
                    if (request.choice == CopyChoice.Password) {
                        inVault({ it.recordItemUse(request.itemId) }) {}
                    }
                },
                onFailure = { error ->
                    val kind = (error as? VaultException)?.kind ?: VaultErrorKind.Internal
                    if (kind == VaultErrorKind.PresenceRequired) {
                        pending = request
                        prompt = PresencePrompt(request.label)
                    } else {
                        failure = kind
                    }
                },
            )
        }
    }

    private fun read(session: VaultSessionHandle, request: Request): ByteArray = when (request.choice) {
        CopyChoice.Username -> session.itemDetail(request.itemId).filledField("username").orEmpty().toByteArray()
        CopyChoice.Email -> session.itemDetail(request.itemId).filledField("email").orEmpty().toByteArray()
        CopyChoice.Password -> session.revealField(request.itemId, ItemKind.Login, PASSWORD_SLOT)
        CopyChoice.Code -> session.currentCode(request.itemId).code.toByteArray()
    }

    fun submitPresence(password: ByteArray) {
        val waiting = pending
        if (waiting == null || prompt?.busy != false) {
            password.fill(0)
            return
        }
        prompt = PresencePrompt(waiting.label, busy = true)
        inVault({ it.grantPresence(password) }, always = { password.fill(0) }) { result ->
            result.fold(
                onSuccess = {
                    dismissPrompt()
                    copy(waiting)
                },
                onFailure = {
                    val kind = (it as? VaultException)?.kind ?: VaultErrorKind.Internal
                    prompt = PresencePrompt(waiting.label, error = kind)
                },
            )
        }
    }

    fun dismissPrompt() {
        prompt = null
        pending = null
    }

    fun onLeft() {
        menu = null
        notice = null
        failure = null
    }

    private fun <T> inVault(
        work: (VaultSessionHandle) -> T,
        always: () -> Unit = {},
        then: (Result<T>) -> Unit,
    ) {
        val expected = generation
        scheduler.runInBackground {
            val result = try {
                Result.success(sessions.withSession(block = work))
            } catch (error: VaultException) {
                Result.failure(error)
            } finally {
                always()
            }
            scheduler.runOnMain {
                if (expected == generation) then(result) else (result.getOrNull() as? ByteArray)?.fill(0)
            }
        }
    }

    private fun clear() {
        generation += 1
        onLeft()
        dismissPrompt()
    }

    override fun onCleared() = release()

    fun release() {
        removeLockListener()
        clear()
        scheduler.shutdown()
    }
}
