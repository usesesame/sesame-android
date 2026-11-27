package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.autofill.Requester
import app.usesesame.android.autofill.RequesterRules
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.Strength
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind

object Copy {
    const val WELCOME_TITLE = "Welcome to Sesame"
    const val WELCOME_BODY = "Your passwords stay encrypted on this phone, where only you can open them."
    val WELCOME_STEPS = listOf(
        "Pick a master password",
        "Write down your recovery kit",
        "Check that you saved it",
    )
    const val WELCOME_CREATE = "Create a new vault"
    const val WELCOME_HAVE_VAULT = "I already use Sesame"
    const val BRING_TITLE = "Bring your vault"
    const val BRING_COMPUTER = "From a computer nearby"
    const val BRING_COMPUTER_DETAIL = "Sesame on a PC on the same Wi-Fi"
    const val BRING_FILE = "From a vault file"
    const val BRING_FILE_DETAIL = "A Sesame vault file on this phone"
    const val BRING_SYNC = "Join Sync"
    const val BRING_SYNC_DETAIL = "A vault that already syncs from your desktop"
    const val IMPORT_PASSWORD_TITLE = "Master password"
    const val IMPORT_PASSWORD_BODY = "Enter the master password for the vault file you chose."
    const val IMPORT_CONFIRM = "Import"
    const val IMPORT_CHOOSE_ANOTHER = "Choose another file"
    const val CREATE_TITLE = "Create your vault"
    const val CREATE_BODY = "This password opens your vault. Sesame cannot reset it for you."
    const val CREATE_SYNC_TITLE = "Set up this phone"
    const val CREATE_SYNC_BODY =
        "Pick a master password for this phone. After you save your recovery kit, Sesame opens Sync."
    const val CREATE_HINT = "Use at least 12 characters. A memorable passphrase is usually best."
    const val VAULT_NAME = "Vault name"
    const val DEFAULT_VAULT_NAME = "My Sesame vault"
    const val CONFIRM_MASTER_PASSWORD = "Confirm master password"
    const val CREATE_ACTION = "Create vault"
    const val KIT_TITLE = "Write this down"
    const val KIT_BODY = "This kit opens your vault if you forget your master password. Sesame shows it only once."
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
    const val VERIFY_BODY = "Type these two groups from the kit you wrote down."
    const val VERIFY_ACTION = "Verify"
    const val VERIFY_SHOW_KIT = "Show my kit again"
    const val DONE_TITLE = "You're all set"
    const val DONE_BODY = "Your vault is ready on this phone. Pick what to do first, or open it now."
    const val DONE_ACTION = "Open my vault"
    const val DONE_NEXT_LABEL = "Next steps"
    const val DONE_IMPORT_TITLE = "Import your logins"
    const val DONE_IMPORT_DETAIL = "From another password manager"
    const val DONE_AUTOFILL_TITLE = "Turn on autofill"
    const val DONE_AUTOFILL_DETAIL = "Fill passwords in apps and browsers"
    const val DONE_AUTOFILL_ON = "Autofill is on"
    const val DONE_BACKUP_TITLE = "Make a backup"
    const val DONE_BACKUP_DETAIL = "Keep an encrypted copy off this phone"
    const val DONE_SYNC_TITLE = "Set up Sync"
    const val DONE_SYNC_DETAIL = "Keep this vault in step with your desktop"
    const val EMPTY_VAULT_TITLE = "Get started"
    const val EMPTY_VAULT_ADD = "Add a login"
    const val EMPTY_VAULT_AUTOFILL = "Turn on autofill"
    const val EMPTY_VAULT_SYNC = "Set up Sync"
    const val STUCK_TITLE = "This vault is not finished"
    const val STUCK_BODY =
        "Sesame cannot show a new recovery kit for this vault. Lock it and restore a backup instead."
    const val RETRY = "Try again"
    const val SETUP_PASSWORDS_DIFFER = "Those master passwords do not match."
    const val SETUP_PASSWORD_TOO_LONG = "That master password is too long, so choose a shorter one."
    const val SETUP_GROUPS_DIFFER = "One or more groups do not match. Check your written kit and try again."
    const val SETUP_GROUPS_STILL_DIFFER =
        "These groups still do not match. Look at your written kit again before trying once more."
    const val SETUP_SAVE_FAILED =
        "Sesame could not save the recovery kit to a file. Try again, or write it down instead."
    const val SETUP_NAME_INVALID = "Choose a vault name of 1 to 64 characters without line breaks."
    const val SETUP_CHECKING = "Checking your vault"
    const val UNLOCK_TITLE = "Unlock your vault"
    const val VAULT_DAMAGED =
        "Sesame could not open the vault file on this phone because it is damaged or in a form Sesame cannot use. Sesame did not change the file, so do not clear Sesame's storage, which would delete the file and any safety copies kept with it. To use your items now, open the vault on another device that syncs it or from an encrypted backup you saved elsewhere."
    const val VAULT_UNREADABLE =
        "Sesame could not read the vault file on this phone, so it could not check your password. Sesame did not change the file. Try again. If it keeps happening, do not clear Sesame's storage, because that deletes the file."
    const val UNLOCK = "Unlock"
    const val MASTER_PASSWORD = "Master password"
    const val LOCK = "Lock"
    const val VAULT = "Vault"
    const val CODES = "Codes"
    const val SETTINGS = "Settings"
    const val RECOVERY_KIT = "Recovery kit"
    const val APP_SETTINGS = "App settings"
    const val SECTION_VAULT = "Vault"
    const val SECTION_SECURITY = "Security"
    const val SECTION_ORGANIZATION = "Organization"
    const val SECTION_APP = "App"
    const val MORE = "More"
    const val DONE = "Done"
    const val MANAGE_TAGS = "Manage tags"
    const val NO_TAGS = "No tags"
    const val CREDENTIALS = "Credentials"
    const val WEBSITES = "Websites"
    const val ORGANIZATION = "Organization"
    const val IDENTITY = "Identity"
    const val CARD_DETAILS = "Card details"
    const val NETWORK = "Network"
    const val KEY_DETAILS = "Key details"
    const val LICENCE_DETAILS = "Licence details"
    const val DOCUMENT_DETAILS = "Document details"
    const val NO_CODES = "No login in this vault has a verification code."
    const val NO_CODE_MATCHES = "No codes match that search."
    const val SEARCH_CODES = "Search codes"
    const val BACK = "Back"
    const val REVEAL = "Reveal"
    const val HIDE = "Hide"
    const val COPY = "Copy"
    const val OPEN = "Open"
    const val OPEN_WEBSITE_FAILED = "Sesame could not open that website on this phone."
    const val VERIFICATION_CODE = "Verification code"
    const val DETAILS = "Details"
    const val NOTES = "Notes"
    const val LEGACY_DATA = "Legacy data"
    const val CUSTOM_FIELDS = "Custom fields"
    const val COLLECTION = "Folder"
    const val LOADING = "Loading"
    const val PRESENCE_TITLE = "Confirm it is you"
    const val PRESENCE_CONFIRM = "Continue"
    const val SECRET_HIDDEN = "Hidden"
    const val SECRET_STORED = "Secret value stored"
    const val NOT_APPLICABLE = "Not applicable"
    const val ITEM_GONE = "That item is no longer in the vault."
    const val CODE_UNAVAILABLE = "Sesame cannot make a code from the saved seed."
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
    const val AUTOFILL_SETTINGS_UNAVAILABLE =
        "Sesame could not open the Android autofill settings. Open Settings on the phone and choose Autofill."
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
    const val ADD = "Add"
    const val ADD_ITEM_TITLE = "Add an item"
    const val EDIT = "Edit"
    const val SAVE = "Save"
    const val SAVING = "Saving"
    const val DISCARD = "Discard"
    const val KEEP_EDITING = "Keep editing"
    const val DISCARD_TITLE = "Save your changes?"
    const val DISCARD_BODY = "This item has changes that are not saved."
    const val EDITOR_CONFLICT =
        "This item was changed somewhere else. Sesame loaded the latest version, so make your changes again."
    const val SECRET_STORED_HINT = "A saved value stays as it is unless you type a new one."
    const val SECRET_REMOVE = "Remove it"
    const val SECRET_REMOVED_HINT = "The saved value is removed when you save."
    const val SECRET_KEEP = "Keep it"
    const val GENERATE = "Generate"
    const val GENERATED_NOTICE = "A generated password is filled in."
    const val FIELD_TITLE = "Name"
    const val FIELD_TAGS = "Tags"
    fun titleFieldHint(kind: ItemKind): String = when (kind) {
        ItemKind.Login -> "How this login appears in your list"
        ItemKind.Card -> "How this card appears in your list, e.g. Everyday card"
        ItemKind.Identity -> "How this identity appears in your list, e.g. Personal or Work"
        ItemKind.SecureNote -> "How this note appears in your list, e.g. Home Wi-Fi"
        ItemKind.WifiNetwork -> "How this network appears in your list, e.g. Home Wi-Fi"
        ItemKind.SshKey -> "How this key appears in your list, e.g. Deploy key"
        ItemKind.SoftwareLicense -> "How this licence appears in your list, e.g. Office suite"
        ItemKind.Document -> "How this document appears in your list, e.g. Passport"
        ItemKind.CustomRecord -> "How this record appears in your list"
    }

    const val FIELD_TAGS_HINT = "Optional. Separate tags with commas."
    const val FIELD_FOLDER = "Folder"
    const val NO_FOLDER = "Unfiled"
    const val FIELD_NOTES = "Notes"
    const val FIELD_WEBSITE = "Website"
    const val FIELD_WEBSITE_HINT = "Used to match this login when filling. A leading www counts as the same site."
    const val FIELD_MORE_WEBSITES = "Additional websites"
    const val FIELD_MORE_WEBSITES_HINT = "One http or https address per line. Sesame does not fill across origins."
    const val FIELD_USERNAME = "Username"
    const val FIELD_USERNAME_HINT = "What the site calls a sign-in name, if it is not your email"
    const val FIELD_EMAIL = "Email"
    const val FIELD_EMAIL_HINT = "Only if the site asks for this separately from a username"
    const val FIELD_PASSWORD = "Password"
    const val FIELD_TOTP = "2FA secret"
    const val FIELD_TOTP_HINT = "Paste the base32 secret or the full otpauth:// link."
    const val SECTION_RECOVERY = "Account recovery"
    const val FIELD_NO_RECOVERY = "This site has no separate recovery options"
    const val FIELD_NO_RECOVERY_HINT = "Use this when there are no backup codes, recovery email, or recovery phone."
    const val FIELD_BACKUP_CODES = "Backup codes"
    const val FIELD_BACKUP_CODES_HINT = "One code per line."
    const val FIELD_RECOVERY_EMAIL = "Recovery email"
    const val FIELD_RECOVERY_PHONE = "Recovery phone"
    const val FIELD_CARDHOLDER = "Cardholder name"
    const val FIELD_CARD_NUMBER = "Card number"
    const val FIELD_EXPIRY_MONTH = "Expiry month"
    const val FIELD_EXPIRY_MONTH_HINT = "MM"
    const val FIELD_EXPIRY_YEAR = "Expiry year"
    const val FIELD_EXPIRY_YEAR_HINT = "YYYY"
    const val FIELD_SECURITY_CODE = "Security code"
    const val FIELD_NETWORK = "Network"
    const val FIELD_LABEL = "Label"
    const val FIELD_FULL_NAME = "Full name"
    const val FIELD_PHONE = "Phone"
    const val SECTION_ADDRESS = "Address"
    const val FIELD_ADDRESS_1 = "Address line 1"
    const val FIELD_ADDRESS_2 = "Address line 2"
    const val FIELD_CITY = "City"
    const val FIELD_REGION = "Region"
    const val FIELD_REGION_HINT = "State or province"
    const val FIELD_POSTAL_CODE = "Postal code"
    const val FIELD_COUNTRY = "Country"
    const val FIELD_NOTE_TITLE = "Title"
    const val FIELD_NOTE_CONTENT = "Content"
    const val FIELD_NOTE_LOCK = "Ask for my master password to open this note"
    const val FIELD_NOTE_LOCKED_HINT =
        "To remove the lock, use Remove the lock on the note's page in the desktop app."
    const val FIELD_SSID = "Network name (SSID)"
    const val FIELD_SECURITY_TYPE = "Security type"
    const val FIELD_SECURITY_TYPE_HINT = "Such as WPA2 or WPA3"
    const val FIELD_KEY_TYPE = "Key type"
    const val FIELD_KEY_TYPE_HINT = "Read from the key you paste"
    const val FIELD_PRIVATE_KEY = "Private key"
    const val FIELD_PUBLIC_KEY = "Public key"
    const val FIELD_PASSPHRASE = "Passphrase"
    const val FIELD_PRODUCT = "Product"
    const val FIELD_LICENCE_KEY = "Licence key"
    const val FIELD_PURCHASED_FROM = "Purchased from"
    const val FIELD_PURCHASE_DATE = "Purchase date"
    const val FIELD_DOCUMENT_TYPE = "Document type"
    const val FIELD_DOCUMENT_TYPE_HINT = "Such as Passport"
    const val FIELD_DOCUMENT_NUMBER = "Document number"
    const val FIELD_ISSUER = "Issuing authority"
    const val FIELD_ISSUE_DATE = "Issue date"
    const val FIELD_EXPIRY_DATE = "Expiry date"
    const val SECTION_FIELDS = "Fields"
    const val SECTION_FIELDS_HINT =
        "Your own labelled values. A secret field stays masked until you reveal it, like a password."
    const val FIELD_CUSTOM_LABEL = "Label"
    const val FIELD_CUSTOM_VALUE = "Value"
    const val FIELD_CUSTOM_KIND = "Kind"
    const val CUSTOM_KIND_TEXT = "Text"
    const val CUSTOM_KIND_SECRET = "Secret"
    const val CUSTOM_KIND_DATE = "Date"
    const val CUSTOM_DATE_HINT = "Such as 2026-10-28"
    const val ADD_FIELD = "Add field"
    const val REMOVE_FIELD = "Remove field"
    const val FAVOURITE_ADD = "Add to favourites"
    const val FAVOURITE_REMOVE = "Remove from favourites"
    const val TAGS = "Tags"
    const val ADD_TAG = "Add a tag"
    const val REMOVE = "Remove"
    const val MOVE_TO_FOLDER = "Move to folder"
    const val CURRENT = "Current"
    const val NO_FOLDERS = "You have no folders yet. Create one in Settings."
    const val HISTORY = "History"
    const val HISTORY_EMPTY = "No saved versions yet. Editing an item keeps its earlier version here for 30 days."
    const val HISTORY_NO_CHANGE = "No field changed"
    const val RESTORE = "Restore"
    const val RESTORE_VERSION_TITLE = "Restore this version?"
    const val RESTORE_VERSION_BODY = "Your current version is kept in History, so you can undo this."
    const val RESTORE_VERSION = "Restore this version"
    const val DELETE = "Delete"
    const val DELETE_BODY = "It moves to Trash and stays there for 30 days. You can restore it from Settings."
    const val TRASH = "Trash"
    const val TRASH_BODY = "Deleted items stay here for 30 days, then Sesame removes them for good."
    const val TRASH_EMPTY = "Trash is empty."
    const val FOLDERS = "Folders"
    const val FOLDERS_EMPTY = "No folders yet."
    const val FOLDER_NAME = "Folder name"
    const val FOLDER_CREATE = "Create"
    const val FOLDER_RENAME = "Rename"
    const val FOLDER_DELETE_BODY = "Items in this folder move out of it. The items stay in your vault."

    fun setupProblem(problem: SetupProblem): String = when (problem) {
        is SetupProblem.Vault -> errorMessage(problem.kind)
        is SetupProblem.Policy -> policyMessage(problem.rule)
        SetupProblem.NameInvalid -> SETUP_NAME_INVALID
        SetupProblem.PasswordsDiffer -> SETUP_PASSWORDS_DIFFER
        SetupProblem.PasswordTooLong -> SETUP_PASSWORD_TOO_LONG
        SetupProblem.GroupsDiffer -> SETUP_GROUPS_DIFFER
        SetupProblem.GroupsStillDiffer -> SETUP_GROUPS_STILL_DIFFER
        SetupProblem.SaveFailed -> SETUP_SAVE_FAILED
    }

    fun setupStep(number: Int) = "Step $number of 3"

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
        "Copied. Sesame clears the clipboard after $seconds seconds."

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

    fun openAction(label: String) = "$OPEN $label"

    fun backupCodes(count: Int?) = if (count == null) "Backup codes" else "Backup codes ($count saved)"

    fun fieldLabel(key: String): String = when (key) {
        "username" -> "Username"
        "email" -> "Email"
        "password" -> "Password"
        "url" -> "Website"
        "urls" -> "Additional websites"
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

    fun fillName(requester: Requester) =
        requester.site?.let { RequesterRules.displayText(it.host) } ?: requester.label

    fun fillDetail(requester: Requester) =
        requester.site?.let { "${RequesterRules.displayText(it.origin)} in ${requester.label}" }
            ?: requester.target.packageName

    fun noLoginForSite(host: String) = "Sesame has no login saved for ${RequesterRules.displayText(host)}."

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

    fun newItemTitle(kind: ItemKind) = "New ${kindNoun(kind)}"

    fun editItemTitle(kind: ItemKind) = "Edit ${kindNoun(kind)}"

    private fun kindNoun(kind: ItemKind): String = when (kind) {
        ItemKind.Login -> "login"
        ItemKind.Card -> "card"
        ItemKind.SecureNote -> "note"
        ItemKind.Identity -> "identity"
        ItemKind.WifiNetwork -> "Wi-Fi network"
        ItemKind.SshKey -> "SSH key"
        ItemKind.SoftwareLicense -> "licence"
        ItemKind.Document -> "document"
        ItemKind.CustomRecord -> "custom record"
    }

    fun titleFieldLabel(kind: ItemKind): String = when (kind) {
        ItemKind.Login -> "Login name"
        ItemKind.SecureNote -> FIELD_NOTE_TITLE
        ItemKind.Identity -> FIELD_LABEL
        else -> FIELD_TITLE
    }

    fun customFieldRowLabel(position: Int, part: String) = "Field $position $part"

    fun customKindLabel(kind: String): String = when (kind) {
        "secret" -> CUSTOM_KIND_SECRET
        "date" -> CUSTOM_KIND_DATE
        else -> CUSTOM_KIND_TEXT
    }

    fun validationMessage(reason: ValidationReason, key: String, label: String): String = when {
        key == "totp" && reason == ValidationReason.Invalid ->
            "The two-factor secret is not valid. Paste a base32 secret or an otpauth:// link."
        key == "url" && reason == ValidationReason.Invalid -> "Enter a valid http or https website address."
        key == "urls" && reason == ValidationReason.Invalid -> "Each website address must use http or https."
        reason == ValidationReason.Required -> "Enter a value for $label."
        reason == ValidationReason.TooLong -> "$label is too long."
        reason == ValidationReason.TooMany -> "$label has too many entries."
        reason == ValidationReason.Invalid -> "$label is not valid."
        reason == ValidationReason.Duplicate -> "$label is already used."
        reason == ValidationReason.FolderMissing -> "That folder no longer exists."
        reason == ValidationReason.KindMismatch -> "This item is a different kind now. Open it again to edit."
        reason == ValidationReason.VaultFull -> "This vault is full, so Sesame cannot save more."
        else -> "$label has something Sesame does not accept."
    }

    fun errorLabel(key: String): String = when (key) {
        "fields" -> "One of the fields"
        "secrets" -> "One of the secret fields"
        else -> "This item"
    }

    fun secretStoredHint(removed: Boolean) = if (removed) SECRET_REMOVED_HINT else SECRET_STORED_HINT

    fun removeTagAction(tag: String) = "Remove tag $tag"

    fun deleteTitle(title: String) = "Delete $title?"

    fun deletedAt(time: String) = "Deleted $time"

    fun restoredNotice(title: String) = "Restored $title."

    fun folderDeleteTitle(name: String) = "Delete $name?"

    fun renameFolderAction(name: String) = "Rename $name"

    fun deleteFolderAction(name: String) = "Delete $name"

    fun historyChange(changed: List<String>): String {
        if (changed.isEmpty()) return HISTORY_NO_CHANGE
        val words = changed.map { it.replaceFirstChar { first -> first.uppercase() } }
        return when (words.size) {
            1 -> "${words[0]} changed"
            2 -> "${words[0]} and ${words[1].replaceFirstChar { it.lowercase() }} changed"
            else -> "${words[0]}, ${words[1].replaceFirstChar { it.lowercase() }} and ${words.size - 2} more changed"
        }
    }

    fun errorMessage(kind: VaultErrorKind): String = when (kind) {
        VaultErrorKind.UnlockFailed -> "Sesame could not unlock the vault with that password."
        VaultErrorKind.InvalidInput -> "That file is not a vault Sesame can read."
        VaultErrorKind.StorageFailed -> "Sesame could not read or write the vault file."
        VaultErrorKind.TooLarge -> "That file is larger than 64 MiB, so Sesame did not import it."
        VaultErrorKind.Locked -> "The vault is locked."
        VaultErrorKind.ItemNotFound -> "That item is no longer in the vault."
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
        VaultErrorKind.RecoveryKitRequired -> "Enter your recovery kit to change the master password."
        VaultErrorKind.CurrentPasswordRequired -> "Enter your current master password to change it."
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
            "This backup was made by a newer version of Sesame than this phone has. This phone needs a newer Sesame to open it."
        VaultErrorKind.BackupNotUpgradable ->
            "Sesame opened this backup but could not bring it up to the current format."
        VaultErrorKind.BackupStale -> "That backup is no longer waiting. Choose it again."
        VaultErrorKind.BackupCaseMismatch -> "The backup check changed. Check the backup again."
        VaultErrorKind.PcVaultMismatch ->
            "This snapshot belongs to a different vault than the PC link remembers. Sesame did not use it."
        VaultErrorKind.SafetyCopyNotFound -> "That safety copy is no longer on this phone."
        VaultErrorKind.RecoveryClockUnavailable -> "Sesame could not read the phone's time since reboot. Try again before requesting a recovery kit."
        VaultErrorKind.RecoveryRequestInvalid -> "Cancel this recovery kit request and request a new one."
        VaultErrorKind.RecoveryNotReady -> "The new recovery kit is not ready yet."
        VaultErrorKind.VaultNewerFormat ->
            "This vault was saved by a newer version of Sesame. Update Sesame on this phone to open it."
        VaultErrorKind.UpgradeNotSaved ->
            "Sesame could not keep a copy of this vault before upgrading it, so it did not open the vault and nothing changed. Try again."
        VaultErrorKind.VaultDamaged -> VAULT_DAMAGED
        VaultErrorKind.VaultUnreadable -> VAULT_UNREADABLE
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
        FillRefusal.UnknownWebsite ->
            "Sesame fills passwords in a browser only on https websites it can identify, and this page did not give a usable address."
        FillRefusal.NotARecognisedBrowser ->
            "This app is not a recognised browser, so Sesame does not fill passwords on web pages that it shows."
        FillRefusal.BrowserSignerNotListed ->
            "This app has the name of a recognised browser but is not signed like it, so Sesame does not fill passwords here."
    }
}
