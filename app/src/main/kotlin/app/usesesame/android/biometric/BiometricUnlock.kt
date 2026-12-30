package app.usesesame.android.biometric

import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.File
import java.io.IOException
import javax.crypto.Cipher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface BiometricKeys {
    fun newSealingCipher(): Cipher
    fun openingCipher(iv: ByteArray): Cipher
    fun delete()
}

sealed interface BiometricAnswer {
    data class Confirmed(val cipher: Cipher) : BiometricAnswer
    data object Dismissed : BiometricAnswer
    data object LockedOut : BiometricAnswer
    data object SensorFailed : BiometricAnswer
}

enum class BiometricOutcome {
    Done,
    Dismissed,
    LockedOut,
    SensorFailed,
    TurnedOff,
}

typealias AskBiometric = suspend (Cipher) -> BiometricAnswer

private const val IV_BYTES = 12
private const val MAX_FILE_BYTES = 16L * 1024

class BiometricUnlock(
    private val file: File,
    private val keys: BiometricKeys,
    private val sessions: SessionHolder,
    private val vaultPath: () -> String,
) {
    val isOn: Boolean
        get() = file.isFile

    suspend fun turnOn(masterPassword: ByteArray, ask: AskBiometric): BiometricOutcome {
        val epoch = sessions.currentEpoch()
        var unlockKey: ByteArray? = null
        var saved = false
        try {
            withContext(Dispatchers.Default) {
                unlockKey = sessions.withSession { it.deviceUnlockKey(masterPassword) }
            }
            val sealing = withContext(Dispatchers.Default) { orNull(keys::newSealingCipher) }
                ?: return BiometricOutcome.SensorFailed
            val answer = ask(sealing)
            if (answer !is BiometricAnswer.Confirmed) return outcome(answer)
            withContext(Dispatchers.Default) {
                val sealed = orNull { answer.cipher.iv + answer.cipher.doFinal(unlockKey) }
                saved = sealed != null && sessions.withEpoch(epoch) { save(sealed) }
            }
            return if (saved) BiometricOutcome.Done else BiometricOutcome.SensorFailed
        } finally {
            masterPassword.fill(0)
            unlockKey?.fill(0)
            if (!saved) turnOff()
        }
    }

    suspend fun unlock(ask: AskBiometric): BiometricOutcome {
        val epoch = sessions.currentEpoch()
        val sealed = withContext(Dispatchers.Default) { load() } ?: return stopUsing()
        val opening = withContext(Dispatchers.Default) {
            orNull { keys.openingCipher(sealed.copyOf(IV_BYTES)) }
        } ?: return stopUsing()
        val answer = ask(opening)
        if (answer !is BiometricAnswer.Confirmed) return outcome(answer)
        return withContext(Dispatchers.Default) {
            val unlockKey = orNull {
                answer.cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
            } ?: return@withContext stopUsing()
            try {
                sessions.unlockWithDeviceKey(vaultPath(), unlockKey, epoch)
                BiometricOutcome.Done
            } catch (failure: VaultException) {
                if (failure.kind != VaultErrorKind.DeviceKeyStale) throw failure
                stopUsing()
            }
        }
    }

    fun turnOff() {
        file.delete()
        orNull(keys::delete)
    }

    private fun stopUsing(): BiometricOutcome {
        turnOff()
        return BiometricOutcome.TurnedOff
    }

    private fun outcome(answer: BiometricAnswer): BiometricOutcome = when (answer) {
        is BiometricAnswer.Confirmed -> BiometricOutcome.Done
        BiometricAnswer.Dismissed -> BiometricOutcome.Dismissed
        BiometricAnswer.LockedOut -> BiometricOutcome.LockedOut
        BiometricAnswer.SensorFailed -> BiometricOutcome.SensorFailed
    }

    private fun load(): ByteArray? = try {
        if (file.length() in (IV_BYTES + 1)..MAX_FILE_BYTES) file.readBytes() else null
    } catch (_: IOException) {
        null
    }

    private fun save(sealed: ByteArray): Boolean {
        val temporary = File(file.parentFile, "${file.name}.tmp")
        return try {
            file.parentFile?.mkdirs()
            temporary.writeBytes(sealed)
            temporary.renameTo(file)
        } catch (_: IOException) {
            false
        } finally {
            temporary.delete()
        }
    }

    private fun <T> orNull(step: () -> T): T? = try {
        step()
    } catch (_: Exception) {
        null
    }
}
