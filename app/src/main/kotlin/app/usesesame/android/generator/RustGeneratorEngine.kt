package app.usesesame.android.generator

import app.usesesame.android.vault.guarded
import uniffi.sesame_mobile.PassphraseOptions as RustPassphraseOptions
import uniffi.sesame_mobile.PasswordOptions as RustPasswordOptions
import uniffi.sesame_mobile.generatePassphrase as rustGeneratePassphrase
import uniffi.sesame_mobile.generatePassword as rustGeneratePassword
import uniffi.sesame_mobile.passphraseEntropyBits as rustPassphraseEntropyBits
import uniffi.sesame_mobile.passwordEntropyBits as rustPasswordEntropyBits

class RustGeneratorEngine : GeneratorEngine {
    override fun generatePassword(options: PasswordOptions): String =
        guarded { rustGeneratePassword(options.toRust()) }

    override fun generatePassphrase(options: PassphraseOptions): String =
        guarded { rustGeneratePassphrase(options.toRust()) }

    override fun passwordEntropyBits(options: PasswordOptions): Int =
        guarded { rustPasswordEntropyBits(options.toRust()).toInt() }

    override fun passphraseEntropyBits(options: PassphraseOptions): Int =
        guarded { rustPassphraseEntropyBits(options.toRust()).toInt() }
}

private fun PasswordOptions.toRust() = RustPasswordOptions(
    length = length.coerceAtLeast(0).toUInt(),
    lowercase = lowercase,
    uppercase = uppercase,
    numbers = numbers,
    symbols = symbols,
    avoidAmbiguous = avoidAmbiguous,
)

private fun PassphraseOptions.toRust() = RustPassphraseOptions(
    wordCount = wordCount.coerceAtLeast(0).toUInt(),
    separator = separator.value,
    capitalize = capitalize,
    includeNumber = includeNumber,
)
