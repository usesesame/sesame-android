package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.RemovalResult
import app.usesesame.android.vault.VaultRemoval
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

enum class RemoveVaultStage {
    Confirm,
    Password,
    Removed,
    Stopped,
}

class RemoveVaultViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val vaultExists: () -> Boolean,
    private val forgetPcLink: (String?) -> Boolean,
) : ViewModel() {
    var stage by mutableStateOf(RemoveVaultStage.Confirm)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var done by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    private var closed = false

    fun open() {
        if (busy) return
        closed = false
        done = false
        error = null
        notice = null
        stage = RemoveVaultStage.Confirm
    }

    fun requestPassword() {
        if (closed || busy || done || stage != RemoveVaultStage.Confirm) return
        error = null
        stage = RemoveVaultStage.Password
    }

    fun backToConfirm() {
        if (closed || busy || done || stage != RemoveVaultStage.Password) return
        error = null
        stage = RemoveVaultStage.Confirm
    }

    fun cancel(): Boolean {
        if (closed || busy) return false
        closed = true
        return true
    }

    fun submit(password: ByteArray) {
        if (closed || busy || done || stage != RemoveVaultStage.Password) {
            password.fill(0)
            return
        }
        busy = true
        error = null
        scheduler.runInBackground {
            var vaultId: String? = null
            val outcome = try {
                vaultId = sessions.withSession { it.vaultId() }
                val removing = sessions.withSession { it }
                Result.success(removing.deleteLocalVault(password))
            } catch (failure: Exception) {
                Result.failure(failure)
            } finally {
                password.fill(0)
            }
            val vaultGone = outcome.fold(
                onSuccess = { it.vault == VaultRemoval.Removed || it.vault == VaultRemoval.LeftoverFiles },
                onFailure = { !runCatching { vaultExists() }.getOrDefault(true) },
            )
            val vaultLocked = vaultGone || outcome.getOrNull()?.vault == VaultRemoval.Kept
            if (vaultLocked) sessions.lock()
            if (vaultGone) runCatching { forgetPcLink(vaultId) }
            scheduler.runOnMain {
                if (closed) return@runOnMain
                busy = false
                outcome.fold(
                    onSuccess = { result -> showResult(result) },
                    onFailure = {
                        val kind = (it as? VaultException)?.kind ?: VaultErrorKind.Internal
                        error = Copy.errorMessage(kind)
                    },
                )
            }
        }
    }

    fun finish() {
        if (closed || busy || done) return
        if (stage != RemoveVaultStage.Removed && stage != RemoveVaultStage.Stopped) return
        done = true
    }

    private fun showResult(result: RemovalResult) {
        val message = RemoveVaultCopy.notice(result)
        if (message == null) {
            done = true
            return
        }
        notice = message
        stage = when (result.vault) {
            VaultRemoval.Removed, VaultRemoval.LeftoverFiles -> RemoveVaultStage.Removed
            VaultRemoval.Kept, VaultRemoval.SyncNotWiped -> RemoveVaultStage.Stopped
        }
    }
}
