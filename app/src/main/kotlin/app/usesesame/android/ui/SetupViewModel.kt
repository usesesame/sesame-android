package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.NewVault
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

const val KIT_GROUPS: Int = 5
const val MAX_VERIFY_ATTEMPTS: Int = 5
const val MAX_VAULT_NAME_LENGTH: Int = 64
const val SCREEN_READER_KIT_MS: Long = 2L * 60 * 1000

enum class SetupStep {
    Create,
    Kit,
    Confirm,
    Done,
    Stuck,
}

sealed interface SetupProblem {
    data class Vault(val kind: VaultErrorKind) : SetupProblem

    data class Policy(val rule: PolicyRule) : SetupProblem

    data object NameInvalid : SetupProblem

    data object PasswordsDiffer : SetupProblem

    data object GroupsDiffer : SetupProblem

    data object GroupsStillDiffer : SetupProblem

    data object SaveFailed : SetupProblem
}

class SetupViewModel(
    private val repository: VaultRepository,
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val random: Random = SecureRandom().asKotlinRandom(),
) : ViewModel() {
    val name = TextFieldState(Copy.DEFAULT_VAULT_NAME)

    var step by mutableStateOf<SetupStep?>(null)
        private set
    var inspected by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<SetupProblem?>(null)
        private set
    var kitSaved by mutableStateOf(false)
        private set
    var confirmGroups by mutableStateOf<List<Int>>(emptyList())
        private set
    var kitReadable by mutableStateOf(false)
        private set

    var kit: ByteArray? = null
        private set

    @Volatile
    private var generation = 0
    private var attempts = 0
    private var checking = false
    private var closed = false
    private var cancelReadable: (() -> Unit)? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { reset() } }

    fun start() {
        if (!closed && step == null && !busy) {
            problem = null
            step = SetupStep.Create
        }
    }

    fun inspect() {
        if (closed || inspected || checking) return
        checking = true
        val id = generation
        scheduler.runInBackground {
            val result = runCatching { sessions.withSession { it.setupComplete() } }
            scheduler.runOnMain { inspected(id, result) }
        }
    }

    private fun inspected(id: Int, result: Result<Boolean>) {
        if (id != generation || closed) return
        checking = false
        result.fold(
            onSuccess = { complete ->
                if (complete) {
                    inspected = true
                } else {
                    resume()
                }
            },
            onFailure = { failure ->
                if (failureKind(failure) != VaultErrorKind.Locked) stick(failure)
            },
        )
    }

    fun resume() {
        if (closed || busy) return
        busy = true
        problem = null
        val id = generation
        scheduler.runInBackground {
            val result = runCatching { sessions.withSession { it.resumeRecoverySetup() } }
            scheduler.runOnMain { resumed(id, result) }
        }
    }

    private fun resumed(id: Int, result: Result<ByteArray>) {
        if (id != generation || closed) {
            result.getOrNull()?.fill(0)
            return
        }
        busy = false
        inspected = true
        result.fold(
            onSuccess = { received ->
                kit = received
                kitSaved = false
                step = SetupStep.Kit
            },
            onFailure = { failure ->
                if (failureKind(failure) == VaultErrorKind.SetupAlreadyComplete) {
                    step = null
                } else if (failureKind(failure) != VaultErrorKind.Locked) {
                    stick(failure)
                }
            },
        )
    }

    private fun stick(failure: Throwable) {
        inspected = true
        problem = SetupProblem.Vault(failureKind(failure))
        step = SetupStep.Stuck
    }

    fun create(password: ByteArray, confirmation: ByteArray) {
        val matches = MessageDigest.isEqual(password, confirmation)
        confirmation.fill(0)
        val vaultName = name.text.toString().trim()
        if (closed || busy || step != SetupStep.Create) {
            password.fill(0)
            return
        }
        if (!validName(vaultName)) {
            password.fill(0)
            problem = SetupProblem.NameInvalid
            return
        }
        if (!matches) {
            password.fill(0)
            problem = SetupProblem.PasswordsDiffer
            return
        }
        busy = true
        problem = null
        val id = ++generation
        val epoch = sessions.currentEpoch()
        scheduler.runInBackground {
            val result = runCatching { repository.createVault(vaultName, password) }
            scheduler.runOnMain { created(id, epoch, result) }
        }
    }

    private fun created(id: Int, epoch: Long, result: Result<NewVault>) {
        if (id != generation || closed) {
            result.getOrNull()?.let { discard(it) }
            return
        }
        busy = false
        result.fold(
            onSuccess = { created ->
                try {
                    sessions.adopt(created.session, epoch)
                } catch (failure: VaultException) {
                    discard(created)
                    if (failure.kind == VaultErrorKind.Locked) {
                        step = null
                    } else {
                        problem = SetupProblem.Vault(failure.kind)
                    }
                    return
                }
                kit = created.recoveryKit
                kitSaved = false
                inspected = true
                step = SetupStep.Kit
            },
            onFailure = { failure -> problem = problemOf(failure) },
        )
    }

    private fun discard(created: NewVault) {
        created.recoveryKit.fill(0)
        runCatching { created.session.lock() }
        runCatching { created.session.close() }
    }

    fun readKitAloud() {
        if (closed || step != SetupStep.Kit || kit == null) return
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

    fun continueFromKit() {
        if (step != SetupStep.Kit || kit == null || busy) return
        stopReadingKit()
        val first = random.nextInt(KIT_GROUPS)
        var second = random.nextInt(KIT_GROUPS - 1)
        if (second >= first) second += 1
        confirmGroups = listOf(first, second).sorted()
        problem = null
        step = SetupStep.Confirm
    }

    fun verify(first: ByteArray, second: ByteArray) {
        val current = kit
        if (closed || busy || step != SetupStep.Confirm || current == null) {
            first.fill(0)
            second.fill(0)
            return
        }
        attempts += 1
        val expected = groupsOf(current)
        val typedFirst = normalised(first)
        val typedSecond = normalised(second)
        val matches = confirmGroups.size == 2 &&
            MessageDigest.isEqual(typedFirst, expected.getOrNull(confirmGroups[0]) ?: ByteArray(0)) and
            MessageDigest.isEqual(typedSecond, expected.getOrNull(confirmGroups[1]) ?: ByteArray(0))
        listOf(first, second, typedFirst, typedSecond).forEach { it.fill(0) }
        expected.forEach { it.fill(0) }
        if (!matches) {
            problem = if (attempts >= MAX_VERIFY_ATTEMPTS) {
                SetupProblem.GroupsStillDiffer
            } else {
                SetupProblem.GroupsDiffer
            }
            return
        }
        busy = true
        problem = null
        val id = ++generation
        val submitted = current.copyOf()
        scheduler.runInBackground {
            val result = runCatching { sessions.withSession { it.completeRecoverySetup(submitted) } }
            submitted.fill(0)
            scheduler.runOnMain { verified(id, result) }
        }
    }

    private fun verified(id: Int, result: Result<Unit>) {
        if (id != generation || closed) return
        busy = false
        val failure = result.exceptionOrNull()
        if (failure != null && failureKind(failure) != VaultErrorKind.SetupAlreadyComplete) {
            if (failureKind(failure) != VaultErrorKind.Locked) problem = problemOf(failure)
            return
        }
        wipeKit()
        confirmGroups = emptyList()
        attempts = 0
        step = SetupStep.Done
    }

    fun saveKit(write: (ByteArray) -> Unit) {
        val current = kit
        if (closed || step != SetupStep.Kit || current == null) return
        val file = KitFile.bytes(current)
        scheduler.runInBackground {
            val saved = runCatching { write(file) }.isSuccess
            file.fill(0)
            scheduler.runOnMain {
                if (!closed && step == SetupStep.Kit) {
                    kitSaved = saved
                    problem = if (saved) null else SetupProblem.SaveFailed
                }
            }
        }
    }

    fun saveKitFailed() {
        if (step == SetupStep.Kit) {
            kitSaved = false
            problem = SetupProblem.SaveFailed
        }
    }

    fun back(): Boolean {
        return when (step) {
            null -> false
            SetupStep.Create -> {
                if (!busy) {
                    problem = null
                    step = null
                }
                true
            }
            SetupStep.Confirm -> {
                if (!busy) {
                    problem = null
                    step = SetupStep.Kit
                }
                true
            }
            SetupStep.Kit, SetupStep.Done, SetupStep.Stuck -> true
        }
    }

    fun finish() {
        if (step == SetupStep.Done) {
            step = null
            problem = null
        }
    }

    fun retry() {
        if (step == SetupStep.Stuck && !busy) {
            step = null
            problem = null
            inspected = false
        }
    }

    fun lock() = sessions.lock()

    private fun reset() {
        generation += 1
        wipeKit()
        step = null
        inspected = false
        checking = false
        busy = false
        problem = null
        kitSaved = false
        confirmGroups = emptyList()
        attempts = 0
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

    private fun validName(value: String): Boolean =
        value.isNotEmpty() && value.length <= MAX_VAULT_NAME_LENGTH && value.none { it.isISOControl() }

    private fun failureKind(failure: Throwable): VaultErrorKind =
        (failure as? VaultException)?.kind ?: VaultErrorKind.Internal

    private fun problemOf(failure: Throwable): SetupProblem {
        val rule = (failure as? VaultException)?.rule
        return when {
            rule != null -> SetupProblem.Policy(rule)
            failureKind(failure) == VaultErrorKind.InvalidInput -> SetupProblem.NameInvalid
            else -> SetupProblem.Vault(failureKind(failure))
        }
    }

    private fun groupsOf(kit: ByteArray): List<ByteArray> {
        val groups = mutableListOf<ByteArray>()
        var start = 0
        for (index in 0..kit.size) {
            if (index == kit.size || kit[index] == DASH) {
                groups.add(kit.copyOfRange(start, index))
                start = index + 1
            }
        }
        return groups
    }

    private fun normalised(typed: ByteArray): ByteArray {
        val kept = ByteArray(typed.size)
        var length = 0
        for (byte in typed) {
            if (byte in NUL..SPACE) continue
            kept[length] = upper(byte)
            length += 1
        }
        val result = kept.copyOf(length)
        kept.fill(0)
        return result
    }

    private fun upper(byte: Byte): Byte =
        if (byte in LOWER_A..LOWER_Z) (byte - CASE_GAP).toByte() else byte

    private companion object {
        const val DASH: Byte = '-'.code.toByte()
        const val NUL: Byte = 0
        const val SPACE: Byte = ' '.code.toByte()
        const val LOWER_A: Byte = 'a'.code.toByte()
        const val LOWER_Z: Byte = 'z'.code.toByte()
        const val CASE_GAP = 32
    }
}
