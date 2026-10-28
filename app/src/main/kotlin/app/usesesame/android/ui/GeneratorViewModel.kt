package app.usesesame.android.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.generator.MAX_PASSWORD_LENGTH
import app.usesesame.android.generator.MAX_WORD_COUNT
import app.usesesame.android.generator.MIN_PASSWORD_LENGTH
import app.usesesame.android.generator.MIN_WORD_COUNT
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.VaultException

enum class GeneratorMode { Password, Passphrase }

class GeneratorViewModel(
    private val engine: GeneratorEngine,
    sessions: SessionHolder,
    private val clipboard: SensitiveClipboard,
) : ViewModel() {
    var mode by mutableStateOf(GeneratorMode.Password)
        private set
    var passwordOptions by mutableStateOf(PasswordOptions())
        private set
    var passphraseOptions by mutableStateOf(PassphraseOptions())
        private set
    var value by mutableStateOf("")
        private set
    var entropyBits by mutableStateOf(0)
        private set
    var copied by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    private val removeLockListener = sessions.addLockListener { clear() }

    fun open() {
        if (value.isEmpty()) regenerate()
    }

    fun selectMode(selected: GeneratorMode) {
        if (mode == selected) return
        mode = selected
        regenerate()
    }

    fun updatePassword(options: PasswordOptions) {
        if (!options.hasCharacterClass) return
        passwordOptions = options.copy(length = options.length.coerceIn(MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH))
        regenerate()
    }

    fun updatePassphrase(options: PassphraseOptions) {
        passphraseOptions = options.copy(wordCount = options.wordCount.coerceIn(MIN_WORD_COUNT, MAX_WORD_COUNT))
        regenerate()
    }

    fun regenerate() {
        copied = false
        try {
            when (mode) {
                GeneratorMode.Password -> {
                    val options = passwordOptions
                    value = engine.generatePassword(options)
                    entropyBits = engine.passwordEntropyBits(options)
                }
                GeneratorMode.Passphrase -> {
                    val options = passphraseOptions
                    value = engine.generatePassphrase(options)
                    entropyBits = engine.passphraseEntropyBits(options)
                }
            }
            failed = false
        } catch (_: VaultException) {
            value = ""
            entropyBits = 0
            failed = true
        }
    }

    fun copy() {
        if (value.isEmpty()) return
        clipboard.copy(value)
        copied = true
    }

    private fun clear() {
        value = ""
        entropyBits = 0
        copied = false
        failed = false
    }

    override fun onCleared() = release()

    fun release() {
        removeLockListener()
        clear()
    }
}
