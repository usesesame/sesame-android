package app.usesesame.android.generator

const val MIN_PASSWORD_LENGTH = 12
const val MAX_PASSWORD_LENGTH = 64
const val MIN_WORD_COUNT = 4
const val MAX_WORD_COUNT = 12

enum class Separator(val value: String) {
    Hyphen("-"),
    Underscore("_"),
    Period("."),
    Space(" "),
}

data class PasswordOptions(
    val length: Int = 20,
    val lowercase: Boolean = true,
    val uppercase: Boolean = true,
    val numbers: Boolean = true,
    val symbols: Boolean = true,
    val avoidAmbiguous: Boolean = true,
) {
    val hasCharacterClass: Boolean
        get() = lowercase || uppercase || numbers || symbols
}

data class PassphraseOptions(
    val wordCount: Int = 6,
    val separator: Separator = Separator.Hyphen,
    val capitalize: Boolean = true,
    val includeNumber: Boolean = true,
)

interface GeneratorEngine {
    fun generatePassword(options: PasswordOptions): String
    fun generatePassphrase(options: PassphraseOptions): String
    fun passwordEntropyBits(options: PasswordOptions): Int
    fun passphraseEntropyBits(options: PassphraseOptions): Int
}

enum class Strength { Weak, Fair, Strong, VeryStrong }

fun strengthOf(entropyBits: Int): Strength = when {
    entropyBits >= 100 -> Strength.VeryStrong
    entropyBits >= 80 -> Strength.Strong
    entropyBits >= 60 -> Strength.Fair
    else -> Strength.Weak
}
