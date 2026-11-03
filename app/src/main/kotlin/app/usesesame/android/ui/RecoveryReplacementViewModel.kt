package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ChangedMasterPassword
import app.usesesame.android.vault.RecoveryReplacementStatus
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

class RecoveryReplacementViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
) : ViewModel() {
    var active by mutableStateOf(false)
        private set
    var status by mutableStateOf<RecoveryReplacementStatus?>(null)
        private set
    var error by mutableStateOf<VaultErrorKind?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var result by mutableStateOf<ChangedMasterPassword?>(null)
        private set
    @Volatile private var pendingPassword: ByteArray? = null
    @Volatile private var generation = 0
    private var closed = false
    private val removeLockListener = sessions.addLockListener {
        pendingPassword?.fill(0)
        scheduler.runOnMain { clear() }
    }

    fun show() { active = true }
    fun open() = run(touch = false) { it.recoveryReplacementStatus() }
    fun cancel() = run { it.cancelRecoveryReplacement(); it.recoveryReplacementStatus() }
    fun request(password: ByteArray) = authorize(password, false)
    fun complete(password: ByteArray) = authorize(password, true)

    private fun run(touch: Boolean = true, action: (app.usesesame.android.vault.VaultSessionHandle) -> RecoveryReplacementStatus) {
        if (busy || closed) return
        busy = true
        error = null
        val id = ++generation
        val epoch = sessions.currentEpoch()
        scheduler.runInBackground {
            val outcome = runCatching {
                sessions.withSession(touch = touch) {
                    if (id != generation || sessions.currentEpoch() != epoch) throw VaultException(VaultErrorKind.Locked)
                    action(it)
                }
            }
            scheduler.runOnMain {
                if (id != generation || closed || sessions.currentEpoch() != epoch) return@runOnMain
                busy = false
                outcome.fold({ status = it }, { error = (it as? VaultException)?.kind ?: VaultErrorKind.Internal })
            }
        }
    }

    private fun authorize(password: ByteArray, complete: Boolean) {
        if (busy || closed) { password.fill(0); return }
        busy = true
        error = null
        val id = ++generation
        val epoch = sessions.currentEpoch()
        pendingPassword = password
        scheduler.runInBackground {
            val outcome = try {
                runCatching {
                    sessions.withSession {
                        if (id != generation || sessions.currentEpoch() != epoch) throw VaultException(VaultErrorKind.Locked)
                        val copy = password.copyOf()
                        try { it.grantPresence(copy) } finally { copy.fill(0) }
                        if (complete) Pair(null, it.completeRecoveryReplacement(password))
                        else Pair(it.requestRecoveryReplacement(), null)
                    }
                }
            } finally { password.fill(0) }
            scheduler.runOnMain {
                val value = outcome.getOrNull()
                if (id != generation || closed || sessions.currentEpoch() != epoch) {
                    value?.second?.recoveryKit?.fill(0)
                    return@runOnMain
                }
                busy = false
                pendingPassword = null
                outcome.fold({ (next, kit) -> status = next ?: status; result = kit }, {
                    error = (it as? VaultException)?.kind ?: VaultErrorKind.Internal
                })
            }
        }
    }

    fun takeResult(): ChangedMasterPassword? = result.also { result = null }
    fun leave() = clear()
    private fun clear() {
        generation++
        active = false
        pendingPassword?.fill(0)
        pendingPassword = null
        result?.recoveryKit?.fill(0)
        result = null
        status = null
        error = null
        busy = false
    }
    override fun onCleared() { closed = true; removeLockListener(); clear(); scheduler.shutdown() }
}
