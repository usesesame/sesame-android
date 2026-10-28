package app.usesesame.android.generator

import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

class FakeGeneratorEngine : GeneratorEngine {
    val passwordCalls = mutableListOf<PasswordOptions>()
    val passphraseCalls = mutableListOf<PassphraseOptions>()
    var failure: VaultException? = null
    private var counter = 0

    override fun generatePassword(options: PasswordOptions): String {
        passwordCalls.add(options)
        failure?.let { throw it }
        counter += 1
        return "fictional-password-$counter"
    }

    override fun generatePassphrase(options: PassphraseOptions): String {
        passphraseCalls.add(options)
        failure?.let { throw it }
        counter += 1
        return "fictional-passphrase-$counter"
    }

    override fun passwordEntropyBits(options: PasswordOptions): Int {
        failure?.let { throw it }
        return options.length
    }

    override fun passphraseEntropyBits(options: PassphraseOptions): Int {
        failure?.let { throw it }
        return options.wordCount * 13
    }

    fun failWith(kind: VaultErrorKind) {
        failure = VaultException(kind)
    }
}
