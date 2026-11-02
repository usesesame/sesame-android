package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.Strength
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.PolicyRule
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
    const val CREATE_VAULT = "Create a new vault"
    const val CREATE_TITLE = "Create your vault"
    const val CREATE_BODY =
        "Choose a master password. You will get a one-time recovery kit to write down."
    const val CREATE_HINT = "Use at least 12 characters. A memorable passphrase is usually best."
    const val VAULT_NAME = "Vault name"
    const val DEFAULT_VAULT_NAME = "My Sesame vault"
    const val CONFIRM_MASTER_PASSWORD = "Confirm master password"
    const val CREATE_ACTION = "Create vault"
    const val KIT_TITLE = "Write this down"
    const val KIT_BODY =
        "You need this kit if you forget your master password. Sesame will not show it again."
    const val KIT_DESCRIPTION =
        "Recovery kit, five groups of five characters. It is drawn on the screen and not read aloud."
    const val KIT_READABLE = "Let my screen reader read the kit"
    const val KIT_READABLE_OFF = "Stop letting my screen reader read the kit"
    const val KIT_READABLE_NOTE =
        "Apps with accessibility access can read the kit while this is on."
    const val KIT_SAVE = "Save as file"
    const val KIT_SAVED = "Saved the file. Move it somewhere Sesame cannot reach."
    const val KIT_NOT_IN_VAULT = "Do not save the kit in this vault."
    const val KIT_CONTINUE = "Continue"
    const val VERIFY_TITLE = "Verify your kit"
    const val VERIFY_BODY = "Enter the groups Sesame asks for to prove you saved the kit."
    const val VERIFY_ACTION = "Verify"
    const val VERIFY_SHOW_KIT = "Show my kit again"
    const val DONE_TITLE = "Your vault is ready"
    const val DONE_BODY = "Setup is finished. Your new vault is empty."
    const val DONE_ACTION = "Open my vault"
    const val STUCK_TITLE = "This vault is not finished"
    const val STUCK_BODY =
        "Sesame cannot show a new recovery kit for this vault. Lock it and restore a backup instead."
    const val RETRY = "Try again"
    const val SETUP_PASSWORDS_DIFFER = "Those master passwords do not match."
    const val SETUP_GROUPS_DIFFER = "One or more groups do not match. Check your written kit and try again."
    const val SETUP_GROUPS_STILL_DIFFER =
        "These groups still do not match. Look at your written kit again before trying once more."
    const val SETUP_SAVE_FAILED =
        "Sesame could not save the recovery kit to a file. Try again, or write it down instead."
    const val SETUP_NAME_INVALID = "Choose a vault name of 1 to 64 characters without line breaks."
    const val SETUP_CHECKING = "Checking your vault"
    const val UNLOCK_TITLE = "Unlock your vault"
    const val UNLOCK = "Unlock"
    const val MASTER_PASSWORD = "Master password"
    const val LOCK = "Lock"
    const val VAULT = "Vault"
    const val CODES = "Codes"
    const val SETTINGS = "Settings"
    const val NO_CODES = "No login in this vault has a verification code."
    const val BACK = "Back"
    const val REVEAL = "Reveal"
    const val HIDE = "Hide"
    const val COPY = "Copy"
    const val VERIFICATION_CODE = "Verification code"
    const val DETAILS = "Details"
    const val NOTES = "Notes"
    const val LEGACY_DATA = "Legacy data"
    const val COLLECTION = "Collection"
    const val LOADING = "Loading"
    const val PRESENCE_TITLE = "Confirm it is you"
    const val PRESENCE_CONFIRM = "Continue"
    const val SECRET_HIDDEN = "Hidden"
    const val SECRET_STORED = "Secret value stored"
    const val NOT_APPLICABLE = "Not applicable"
    const val ITEM_GONE = "That item is no longer in the vault."
    const val CODE_UNAVAILABLE = "Sesame cannot make a code from the saved seed."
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

    fun setupProblem(problem: SetupProblem): String = when (problem) {
        is SetupProblem.Vault -> errorMessage(problem.kind)
        is SetupProblem.Policy -> policyMessage(problem.rule)
        SetupProblem.NameInvalid -> SETUP_NAME_INVALID
        SetupProblem.PasswordsDiffer -> SETUP_PASSWORDS_DIFFER
        SetupProblem.GroupsDiffer -> SETUP_GROUPS_DIFFER
        SetupProblem.GroupsStillDiffer -> SETUP_GROUPS_STILL_DIFFER
        SetupProblem.SaveFailed -> SETUP_SAVE_FAILED
    }

    fun kitSpelled(kit: ByteArray): String =
        String(kit, Charsets.US_ASCII).split('-').mapIndexed { index, group ->
            "${kitGroup(index + 1)}: ${group.map { it.toString() }.joinToString(", ")}"
        }.joinToString(". ")

    fun kitGroup(number: Int) = "Group $number"

    fun policyMessage(rule: PolicyRule): String = when (rule) {
        PolicyRule.TooShort -> "Use a master password with at least 12 characters."
        PolicyRule.KnownPattern ->
            "That master password follows a pattern attackers try first. Choose another one, or use a generated passphrase."
        PolicyRule.TooWeak ->
            "That master password is too easy to guess. Add more words or characters, or use a generated passphrase."
    }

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

    fun presenceBody(label: String) =
        "Enter your master password to use $label. It stays unlocked for 2 minutes."

    fun copied(label: String) = "Copied $label. Sesame clears it from the clipboard after 30 seconds."

    fun secondsLeft(seconds: Int) = "$seconds s"

    fun revealAction(label: String) = "$REVEAL $label"

    fun hideAction(label: String) = "$HIDE $label"

    fun copyAction(label: String) = "$COPY $label"

    fun backupCodes(count: Int?) = if (count == null) "Backup codes" else "Backup codes ($count saved)"

    fun fieldLabel(key: String): String = when (key) {
        "username" -> "Username"
        "email" -> "Email"
        "password" -> "Password"
        "url" -> "Website"
        "urls" -> "More websites"
        "recoveryEmail" -> "Recovery email"
        "recoveryPhone" -> "Recovery phone"
        "recoveryNotApplicable" -> "Recovery"
        "backupCodes" -> "Backup codes"
        "fullName" -> "Full name"
        "phone" -> "Phone"
        "addressLine1" -> "Address"
        "addressLine2" -> "Address line 2"
        "city" -> "City"
        "region" -> "Region"
        "postalCode" -> "Postal code"
        "country" -> "Country"
        "content" -> "Content"
        "cardholderName" -> "Cardholder"
        "number" -> "Card number"
        "expiry" -> "Expiry"
        "securityCode" -> "Security code"
        "brand" -> "Brand"
        "ssid" -> "Network name"
        "securityType" -> "Security"
        "keyType" -> "Key type"
        "publicKey" -> "Public key"
        "privateKey" -> "Private key"
        "passphrase" -> "Passphrase"
        "productName" -> "Product"
        "licenseKey" -> "Licence key"
        "purchasedFrom" -> "Purchased from"
        "purchaseDate" -> "Purchase date"
        "documentType" -> "Type"
        "documentNumber" -> "Number"
        "issuingAuthority" -> "Issuing authority"
        "issueDate" -> "Issued"
        "expiryDate" -> "Expires"
        "attachmentCount" -> "Attachments"
        "notes" -> "Notes"
        else -> key
    }

    fun customFieldLabel(label: String, key: String): String =
        label.ifBlank { "Field ${(key.substringAfter(':').toIntOrNull() ?: 0) + 1}" }

    fun legacyFieldLabel(label: String): String = label.ifBlank { "Imported field" }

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
        VaultErrorKind.PresenceRequired -> "Enter your master password to continue."
        VaultErrorKind.PresenceCooldown -> "Too many attempts. Wait a moment and try again."
        VaultErrorKind.PasswordIncorrect -> "That master password does not open this vault."
        VaultErrorKind.WrongKind, VaultErrorKind.UnknownSlot -> "Sesame cannot show that field."
        VaultErrorKind.EmptySlot -> "Nothing is saved in that field."
        VaultErrorKind.CodeUnavailable -> CODE_UNAVAILABLE
        VaultErrorKind.DestinationExists -> "A vault already exists on this phone."
        VaultErrorKind.PolicyFailed -> "That master password does not meet the rules."
        VaultErrorKind.WrongRecoveryKit -> "That recovery kit is not correct."
        VaultErrorKind.SetupAlreadyComplete -> "This vault has already finished recovery setup."
        VaultErrorKind.SetupNotResumable ->
            "This unfinished vault already holds data, so Sesame cannot restart its setup."
        VaultErrorKind.Internal -> "Something went wrong inside Sesame."
        VaultErrorKind.RevisionConflict -> "This item changed after you opened it. Open it again to edit."
        VaultErrorKind.IdTaken -> "An item with that id already exists."
        VaultErrorKind.Validation -> "Sesame could not save that item. Check the fields and try again."
        VaultErrorKind.ImportUnknownFormat -> "Choose a supported import type before selecting a file."
        VaultErrorKind.ImportTooLarge -> "That export file is larger than 25 MiB, so Sesame did not read it."
        VaultErrorKind.ImportParseFailed ->
            "Sesame could not read that file as this kind of export. Check the import type and choose the file again."
        VaultErrorKind.ImportStale -> "That import is no longer waiting. Choose the export file again."
        VaultErrorKind.BackupUnreadable -> "That file is not a Sesame backup that Sesame can read."
        VaultErrorKind.BackupWrongSecret -> "That master password or recovery kit does not open this backup."
        VaultErrorKind.BackupNewerFormat ->
            "This backup was made by a newer version of Sesame. Update Sesame and try again."
        VaultErrorKind.BackupNotUpgradable ->
            "Sesame opened this backup but could not bring it up to the current format."
        VaultErrorKind.BackupStale -> "That backup is no longer waiting. Choose it again."
        VaultErrorKind.BackupCaseMismatch -> "The backup check changed. Check the backup again."
        VaultErrorKind.SafetyCopyNotFound -> "That safety copy is no longer on this phone."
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
