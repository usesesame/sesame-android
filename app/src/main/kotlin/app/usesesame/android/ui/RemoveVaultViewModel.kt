package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

enum class RemoveVaultStage {
    Confirm,
    Password,
}

class RemoveVaultViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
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

    private var closed = false

    fun open() {
        if (busy) return
        closed = false
        done = false
        error = null
        stage = RemoveVaultStage.Confirm
    }

    fun requestPassword() {
        if (closed || busy || done) return
        error = null
        stage = RemoveVaultStage.Password
    }

    fun backToConfirm() {
        if (closed || busy || done) return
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
            val outcome = try {
                val vaultId = sessions.withSession { it.vaultId() }
                sessions.withSession { it.deleteLocalVault(password) }
                sessions.lock()
                runCatching { forgetPcLink(vaultId) }
                Result.success(Unit)
            } catch (failure: Exception) {
                Result.failure(failure)
            } finally {
                password.fill(0)
            }
            scheduler.runOnMain {
                if (closed) return@runOnMain
                busy = false
                outcome.fold(
                    onSuccess = { done = true },
                    onFailure = {
                        val kind = (it as? VaultException)?.kind ?: VaultErrorKind.Internal
                        error = Copy.errorMessage(kind)
                    },
                )
            }
        }
    }
}
