package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ChangedMasterPassword
import app.usesesame.android.vault.PolicyResult
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

enum class PasswordChangeStep {
    Credentials,
    NewPassword,
    Kit,
    Confirm,
    Done,
}

sealed interface PasswordChangeProblem {
    data class Vault(val kind: VaultErrorKind) : PasswordChangeProblem

    data class Policy(val rule: PolicyRule) : PasswordChangeProblem

    data object PasswordsDiffer : PasswordChangeProblem

    data object PasswordTooLong : PasswordChangeProblem

    data object GroupsDiffer : PasswordChangeProblem

    data object GroupsStillDiffer : PasswordChangeProblem

    data object SaveFailed : PasswordChangeProblem
}

class PasswordChangeViewModel(
    private val repository: VaultRepository,
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val random: Random = SecureRandom().asKotlinRandom(),
    private val inSync: () -> Boolean = { false },
) : ViewModel() {
    var step by mutableStateOf(PasswordChangeStep.Credentials)
        private set
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<PasswordChangeProblem?>(null)
        private set
    var livePolicy by mutableStateOf<PolicyRule?>(null)
        private set
    var kitSaved by mutableStateOf(false)
        private set
    var kitReadable by mutableStateOf(false)
        private set
    var confirmGroups by mutableStateOf<List<Int>>(emptyList())
        private set
    var safetyCopiesRemaining by mutableStateOf<UInt?>(0u)
        private set

    var recoveryUnlockFlow by mutableStateOf(false)
        private set
    var replacement by mutableStateOf(false)
        private set

    var kit: ByteArray? = null
        private set

    @Volatile
    private var generation = 0
    private var checkGeneration = 0
    private var attempts = 0
    private var closed = false
    private var heldPassword: ByteArray? = null
    private var heldKit: ByteArray? = null
    private var cancelReadable: (() -> Unit)? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset() } }

    fun beginRecovery(recoveryKit: ByteArray) {
        if (closed || busy || step != PasswordChangeStep.Credentials) {
            recoveryKit.fill(0)
            return
        }
        continueFromCredentials(ByteArray(0), recoveryKit)
        if (step == PasswordChangeStep.NewPassword) recoveryUnlockFlow = true
    }

    fun acceptReplacement(value: ChangedMasterPassword) {
        if (closed || busy) { value.recoveryKit.fill(0); return }
        reset()
        replacement = true
        kit = value.recoveryKit
        safetyCopiesRemaining = value.safetyCopiesRemaining
        step = PasswordChangeStep.Kit
    }

    fun continueFromCredentials(currentPassword: ByteArray, recoveryKit: ByteArray) {
        if (closed || busy || step != PasswordChangeStep.Credentials) {
            currentPassword.fill(0)
            recoveryKit.fill(0)
            return
        }
        if (recoveryKit.all { it.toInt() in WHITESPACE_RANGE }) {
            currentPassword.fill(0)
            recoveryKit.fill(0)
            problem = PasswordChangeProblem.Vault(VaultErrorKind.RecoveryKitRequired)
            return
        }
        wipeHeld()
        heldPassword = if (currentPassword.isEmpty()) null else currentPassword
        heldKit = recoveryKit
        problem = null
        livePolicy = null
        step = PasswordChangeStep.NewPassword
    }

    fun checkNewPassword(password: ByteArray) {
        if (closed || step != PasswordChangeStep.NewPassword) {
            password.fill(0)
            return
        }
        val id = ++checkGeneration
        if (password.isEmpty()) {
            livePolicy = null
            return
        }
        scheduler.runInBackground {
            val result = runCatching { repository.checkMasterPassword(password) }
            password.fill(0)
            scheduler.runOnMain { checked(id, result) }
        }
    }

    private fun checked(id: Int, result: Result<PolicyResult>) {
        if (id != checkGeneration || closed || step != PasswordChangeStep.NewPassword) return
        livePolicy = result.getOrNull()?.failedRule
    }

    fun submit(newPassword: ByteArray, confirmation: ByteArray) {
        val matches = MessageDigest.isEqual(newPassword, confirmation)
        confirmation.fill(0)
        if (closed || busy || step != PasswordChangeStep.NewPassword) {
            newPassword.fill(0)
            return
        }
        if (!matches) {
            newPassword.fill(0)
            problem = PasswordChangeProblem.PasswordsDiffer
            return
        }
        if (newPassword.isEmpty()) {
            problem = PasswordChangeProblem.Policy(PolicyRule.TooShort)
            return
        }
        busy = true
        problem = null
        checkGeneration += 1
        val id = ++generation
        val epoch = sessions.currentEpoch()
        val password = heldPassword?.copyOf()
        val recoveryKit = heldKit?.copyOf()
        scheduler.runInBackground {
            val result = try {
                runCatching {
                    if (unreadable(newPassword)) throw NewPasswordUnreadable
                    sessions.withSession {
                        if (id != generation || sessions.currentEpoch() != epoch) throw VaultException(VaultErrorKind.Locked)
                        it.changeMasterPassword(password, recoveryKit, newPassword)
                    }
                }
            } finally {
                password?.fill(0)
                recoveryKit?.fill(0)
                newPassword.fill(0)
            }
            scheduler.runOnMain { changed(id, result) }
        }
    }

    private fun changed(id: Int, result: Result<ChangedMasterPassword>) {
        if (id != generation || closed) {
            result.getOrNull()?.recoveryKit?.fill(0)
            return
        }
        busy = false
        result.fold(
            onSuccess = { received ->
                wipeHeld()
                kit = received.recoveryKit
                safetyCopiesRemaining = received.safetyCopiesRemaining
                kitSaved = false
                livePolicy = null
                problem = null
                step = PasswordChangeStep.Kit
            },
            onFailure = ::failed,
        )
    }

    private fun failed(failure: Throwable) {
        val error = failure as? VaultException
        val kind = error?.kind ?: VaultErrorKind.Internal
        when {
            failure === NewPasswordUnreadable -> problem = PasswordChangeProblem.PasswordTooLong
            kind == VaultErrorKind.Locked -> Unit
            error?.rule != null -> problem = PasswordChangeProblem.Policy(error.rule)
            kind in CREDENTIAL_KINDS -> backToCredentials(PasswordChangeProblem.Vault(kind))
            else -> problem = PasswordChangeProblem.Vault(kind)
        }
    }

    private fun unreadable(password: ByteArray): Boolean = try {
        repository.checkMasterPassword(password.copyOf())
        false
    } catch (failure: VaultException) {
        failure.kind == VaultErrorKind.InvalidInput
    }

    private fun backToCredentials(reason: PasswordChangeProblem?) {
        wipeHeld()
        checkGeneration += 1
        livePolicy = null
        problem = reason
        step = PasswordChangeStep.Credentials
    }

    fun readKitAloud() {
        if (closed || step != PasswordChangeStep.Kit || kit == null) return
        stopReadingKit()
        kitReadable = true
        cancelReadable = scheduler.postDelayed(SCREEN_READER_KIT_MS) {
            cancelReadable = null
            kitReadable = false
        }
    }

    fun stopReadingKit() {
        cancelReadable?.invoke()
        cancelReadable = null
        kitReadable = false
    }

    fun saveKit(write: (ByteArray) -> Unit) {
        val current = kit
        if (closed || step != PasswordChangeStep.Kit || current == null) return
        val file = KitFile.bytes(current)
        scheduler.runInBackground {
            val saved = runCatching { write(file) }.isSuccess
            file.fill(0)
            scheduler.runOnMain {
                if (!closed && step == PasswordChangeStep.Kit) {
                    kitSaved = saved
                    problem = if (saved) null else PasswordChangeProblem.SaveFailed
                }
            }
        }
    }

    fun saveKitFailed() {
        if (step == PasswordChangeStep.Kit) {
            kitSaved = false
            problem = PasswordChangeProblem.SaveFailed
        }
    }

    fun continueFromKit() {
        if (closed || step != PasswordChangeStep.Kit || kit == null || busy) return
        stopReadingKit()
        confirmGroups = KitGroupCheck.pick(random)
        problem = null
        step = PasswordChangeStep.Confirm
    }

    fun verify(first: ByteArray, second: ByteArray) {
        val current = kit
        if (closed || busy || step != PasswordChangeStep.Confirm || current == null) {
            first.fill(0)
            second.fill(0)
            return
        }
        attempts += 1
        if (!KitGroupCheck.matches(current, confirmGroups, first, second)) {
            problem = if (attempts >= MAX_VERIFY_ATTEMPTS) {
                PasswordChangeProblem.GroupsStillDiffer
            } else {
                PasswordChangeProblem.GroupsDiffer
            }
            return
        }
        wipeKit()
        confirmGroups = emptyList()
        attempts = 0
        problem = null
        step = PasswordChangeStep.Done
    }

    fun back(): Boolean = when (step) {
        PasswordChangeStep.Credentials, PasswordChangeStep.Done -> false
        PasswordChangeStep.NewPassword -> {
            if (!busy) backToCredentials(null)
            true
        }
        PasswordChangeStep.Kit -> true
        PasswordChangeStep.Confirm -> {
            if (!busy) {
                problem = null
                step = PasswordChangeStep.Kit
            }
            true
        }
    }

    fun keepsVaultKey(): Boolean = !closed && runCatching(inSync).getOrDefault(false)

    fun leave() = reset()

    private fun reset() {
        generation += 1
        checkGeneration += 1
        wipeHeld()
        wipeKit()
        step = PasswordChangeStep.Credentials
        busy = false
        problem = null
        livePolicy = null
        kitSaved = false
        confirmGroups = emptyList()
        safetyCopiesRemaining = 0u
        replacement = false
        recoveryUnlockFlow = false
        attempts = 0
    }

    private fun wipeHeld() {
        heldPassword?.fill(0)
        heldPassword = null
        heldKit?.fill(0)
        heldKit = null
    }

    private fun wipeKit() {
        stopReadingKit()
        kit?.fill(0)
        kit = null
    }

    override fun onCleared() = release()

    fun release() {
        closed = true
        removeLockListener()
        reset()
        scheduler.shutdown()
    }

    private object NewPasswordUnreadable : Exception()

    private companion object {
        val WHITESPACE_RANGE: IntRange = 0..' '.code
        val CREDENTIAL_KINDS = setOf(
            VaultErrorKind.PasswordIncorrect,
            VaultErrorKind.WrongRecoveryKit,
            VaultErrorKind.PresenceCooldown,
            VaultErrorKind.RecoveryKitRequired,
            VaultErrorKind.CurrentPasswordRequired,
            VaultErrorKind.InvalidInput,
        )
    }
}
