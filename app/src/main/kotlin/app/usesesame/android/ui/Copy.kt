package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.Strength
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.VaultErrorKind

object Copy {
    const val IMPORT_TITLE = "Import a vault"
    const val IMPORT_BODY =
        "Choose a Sesame vault file on this phone. Sesame copies it into its own storage and does not keep access to the original file."
    const val IMPORT_CHOOSE = "Import a vault file"
    const val IMPORT_PASSWORD_TITLE = "Master password"
    const val IMPORT_PASSWORD_BODY = "Enter the master password for the vault file you chose."
    const val IMPORT_CONFIRM = "Import"
    const val IMPORT_CHOOSE_ANOTHER = "Choose another file"
    const val UNLOCK_TITLE = "Unlock your vault"
    const val UNLOCK = "Unlock"
    const val MASTER_PASSWORD = "Master password"
    const val LOCK = "Lock"
    const val VAULT = "Vault"
    const val CODES = "Codes"
    const val SETTINGS = "Settings"
    const val CODES_LATER = "Verification codes come in a later version of Sesame."
    const val SETTINGS_LATER = "More settings come in a later version of Sesame."
    const val SEARCH = "Search this vault"
    const val FAVOURITES = "Favourites"
    const val RECENT = "Recent"
    const val ALL_ITEMS = "All items"
    const val FAVOURITE = "Favourite"
    const val KIND_FILTER = "Filter by kind"
    const val KIND_ALL = "All"
    const val NO_RESULTS = "No items match that search."
    const val NO_ITEMS = "This vault has no items."
    const val NO_ITEMS_OF_KIND = "This vault has no items of this kind."
    const val NO_MATCHES = "No logins match."
    const val FILTER = "Filter logins"
    const val AUTOFILL = "Autofill"
    const val AUTOFILL_SELECTED = "Sesame is your autofill service."
    const val AUTOFILL_NOT_SELECTED =
        "Sesame is not your autofill service. Choose it in Android settings to fill logins in other apps."
    const val AUTOFILL_SETTINGS = "Autofill settings"
    const val CANCEL = "Cancel"
    const val CLOSE = "Close"
    const val FILL = "Fill"
    const val REFUSED_TITLE = "Sesame can't fill here"
    const val GENERATOR = "Generator"
    const val GENERATOR_MODE = "Kind of secret"
    const val GENERATOR_PASSWORD = "Password"
    const val GENERATOR_PASSPHRASE = "Passphrase"
    const val GENERATOR_COPY = "Copy"
    const val GENERATOR_AGAIN = "Generate again"
    const val GENERATOR_LENGTH = "Length"
    const val GENERATOR_CHARACTERS = "Characters"
    const val GENERATOR_LOWERCASE = "Lowercase"
    const val GENERATOR_UPPERCASE = "Uppercase"
    const val GENERATOR_NUMBERS = "Numbers"
    const val GENERATOR_SYMBOLS = "Symbols"
    const val GENERATOR_AMBIGUOUS = "Avoid similar characters"
    const val GENERATOR_AMBIGUOUS_HINT = "Leaves out I, l, 1, O, 0 and o."
    const val GENERATOR_WORDS = "Words"
    const val GENERATOR_SEPARATOR = "Separator"
    const val GENERATOR_CAPITALISE = "Capitalise each word"
    const val GENERATOR_NUMBER = "Add a number"
    const val GENERATOR_NUMBER_HINT = "Adds one digit to a random word."
    const val GENERATOR_FAILED = "Sesame could not generate a value. Try again."
    const val GENERATOR_VALUE = "Generated value"

    fun generatorCopied(seconds: Int) =
        "Copied. It clears from the clipboard after $seconds seconds if nothing else was copied."

    fun generatorStrength(strength: Strength): String = when (strength) {
        Strength.Weak -> "Weak"
        Strength.Fair -> "Fair"
        Strength.Strong -> "Strong"
        Strength.VeryStrong -> "Very strong"
    }

    fun generatorEntropy(bits: Int, strength: Strength) =
        "About $bits bits. ${generatorStrength(strength)}."

    fun generatorLength(length: Int) = "$length characters"

    fun generatorWordCount(count: Int) = "$count words"

    fun separatorLabel(separator: Separator): String = when (separator) {
        Separator.Hyphen -> "Hyphen"
        Separator.Underscore -> "Underscore"
        Separator.Period -> "Period"
        Separator.Space -> "Space"
    }

    fun fillTitle(appLabel: String) = "Fill in $appLabel"

    fun confirmTitle(username: String, appLabel: String) = "Fill $username into $appLabel?"

    fun confirmBody(loginTitle: String, packageName: String) =
        "Sesame will send the username and password from $loginTitle to $packageName."

    fun kindLabel(kind: ItemKind): String = when (kind) {
        ItemKind.Login -> "Login"
        ItemKind.Card -> "Card"
        ItemKind.SecureNote -> "Note"
        ItemKind.Identity -> "Identity"
        ItemKind.WifiNetwork -> "Wi-Fi network"
        ItemKind.SshKey -> "SSH key"
        ItemKind.SoftwareLicense -> "Licence"
        ItemKind.Document -> "Document"
        ItemKind.CustomRecord -> "Custom record"
    }

    fun kindFilterLabel(kind: ItemKind?): String = when (kind) {
        null -> KIND_ALL
        ItemKind.Login -> "Logins"
        ItemKind.Card -> "Cards"
        ItemKind.SecureNote -> "Notes"
        ItemKind.Identity -> "Identities"
        ItemKind.WifiNetwork -> "Wi-Fi networks"
        ItemKind.SshKey -> "SSH keys"
        ItemKind.SoftwareLicense -> "Licences"
        ItemKind.Document -> "Documents"
        ItemKind.CustomRecord -> "Custom records"
    }

    fun errorMessage(kind: VaultErrorKind): String = when (kind) {
        VaultErrorKind.UnlockFailed -> "Sesame could not unlock the vault with that password."
        VaultErrorKind.InvalidInput -> "That file is not a vault Sesame can read."
        VaultErrorKind.StorageFailed -> "Sesame could not read or write the vault file."
        VaultErrorKind.TooLarge -> "That file is larger than 64 MiB, so Sesame did not import it."
        VaultErrorKind.Locked -> "The vault is locked."
        VaultErrorKind.ItemNotFound -> "That login is no longer in the vault."
        VaultErrorKind.ReleaseRefused -> "Sesame did not release that login. Try again."
        VaultErrorKind.TooManyPendingReleases -> "Too many fills are waiting. Wait a moment and try again."
        VaultErrorKind.Internal -> "Something went wrong inside Sesame."
    }

    fun refusalMessage(refusal: FillRefusal): String = when (refusal) {
        FillRefusal.NoPasswordField -> "This screen has no password field."
        FillRefusal.TooComplex -> "This screen is too complex for Sesame to read."
        is FillRefusal.UnsafeRequester -> when (refusal.reason) {
            RefusalReason.OwnPackage -> "Sesame does not fill its own screens."
            RefusalReason.NoSigningCertificate ->
                "Sesame could not read the signing certificate of the app that is asking."
            RefusalReason.NoPackage, RefusalReason.UnknownPackage ->
                "Sesame could not tell which app is asking."
        }
    }
}
