package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.autofill.Requester
import app.usesesame.android.autofill.RequesterRules
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.Strength
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind

object Copy {
    const val WELCOME_TITLE = "Welcome to Sesame"
    const val WELCOME_BODY = "Your passwords stay encrypted on this phone."
    val WELCOME_STEPS = listOf(
        "Pick a master password",
        "Write down your recovery kit",
        "Check that you saved it",
    )
    const val WELCOME_CREATE = "Create a new vault"
    const val WELCOME_HAVE_VAULT = "I already use Sesame"
    const val BRING_TITLE = "Bring your vault"
    const val BRING_COMPUTER = "From a computer nearby"
    const val BRING_COMPUTER_DETAIL = "On the same Wi-Fi"
    const val BRING_FILE = "From a vault file"
    const val BRING_FILE_DETAIL = "Already on this phone"
    const val BRING_SYNC = "Join Sync"
    const val BRING_SYNC_DETAIL = "A vault your desktop syncs"
    const val IMPORT_PASSWORD_TITLE = "Master password"
    const val IMPORT_PASSWORD_BODY = "Use the one for the file you chose."
    const val IMPORT_CONFIRM = "Import"
    const val IMPORT_CHOOSE_ANOTHER = "Choose another file"
    const val CREATE_TITLE = "Create your vault"
    const val CREATE_BODY = "Pick a password you'll remember. Sesame can't reset it."
    const val CREATE_SYNC_TITLE = "Set up this phone"
    const val CREATE_SYNC_BODY = "Pick a master password for this phone. Sync comes after your recovery kit."
    const val CREATE_HINT = "At least 12 characters. A passphrase works well."
    const val VAULT_NAME = "Vault name"
    const val DEFAULT_VAULT_NAME = "My Sesame vault"
    const val CONFIRM_MASTER_PASSWORD = "Confirm master password"
    const val CREATE_ACTION = "Create vault"
    const val KIT_TITLE = "Write this down"
    const val KIT_BODY = "It opens your vault if you forget your password. You see it only once."
    const val KIT_DESCRIPTION =
        "Recovery kit, five groups of five characters. It is drawn on the screen and not read aloud."
    const val KIT_READABLE = "Let my screen reader read it"
    const val KIT_READABLE_OFF = "Stop my screen reader reading it"
    const val KIT_READABLE_NOTE = "Other apps with accessibility access can read it too."
    const val KIT_SAVE = "Save as file"
    const val KIT_SAVED = "Saved. Move it somewhere safe."
    const val KIT_NOT_IN_VAULT = "Don't keep it in this vault."
    const val KIT_CONTINUE = "Continue"
    const val VERIFY_TITLE = "Verify your kit"
    const val VERIFY_BODY = "Type these two groups from your kit."
    const val VERIFY_ACTION = "Verify"
    const val VERIFY_SHOW_KIT = "Show my kit again"
    const val DONE_TITLE = "You're all set"
    const val DONE_BODY = "Your vault is ready."
    const val DONE_ACTION = "Open my vault"
    const val DONE_NEXT_LABEL = "Next steps"
    const val DONE_IMPORT_TITLE = "Import your logins"
    const val DONE_IMPORT_DETAIL = "From another password manager"
    const val DONE_AUTOFILL_TITLE = "Turn on autofill"
    const val DONE_AUTOFILL_DETAIL = "In apps and browsers"
    const val DONE_AUTOFILL_ON = "Autofill is on"
    const val DONE_BACKUP_TITLE = "Make a backup"
    const val DONE_BACKUP_DETAIL = "Save an encrypted copy"
    const val DONE_SYNC_TITLE = "Set up Sync"
    const val DONE_SYNC_DETAIL = "Keep up with your desktop"
    const val EMPTY_VAULT_TITLE = "Get started"
    const val EMPTY_VAULT_ADD = "Add a login"
    const val EMPTY_VAULT_AUTOFILL = "Turn on autofill"
    const val EMPTY_VAULT_SYNC = "Set up Sync"
    const val STUCK_TITLE = "This vault isn't finished"
    const val STUCK_BODY = "Sesame can't make a new recovery kit for it. Lock it and restore a backup."
    const val RETRY = "Try again"
    const val SETUP_PASSWORDS_DIFFER = "The passwords don't match."
    const val SETUP_PASSWORD_TOO_LONG = "That password is too long."
    const val SETUP_GROUPS_DIFFER = "That doesn't match your kit. Check it and try again."
    const val SETUP_GROUPS_STILL_DIFFER = "Still no match. Look at your written kit again."
    const val SETUP_SAVE_FAILED = "Sesame couldn't save the file. Try again or write it down."
    const val SETUP_NAME_INVALID = "Use a name of 1 to 64 characters."
    const val SETUP_CHECKING = "Checking your vault"
    const val UNLOCK_TITLE = "Open Sesame"
    const val VAULT_DAMAGED =
        "Sesame can't open this vault file. Use another synced device or a backup, and don't clear Sesame's storage."
    const val VAULT_UNREADABLE =
        "Sesame couldn't read the vault file. Try again, and don't clear Sesame's storage, because that deletes it."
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
    const val SECTION_APP = "App"
    const val MORE = "More"
    const val DONE = "Done"
    const val MANAGE_TAGS = "Manage tags"
    const val NO_TAGS = "No tags"
    const val CREDENTIALS = "Credentials"
    const val WHERE_IT_FILLS = "Where Sesame fills it"
    const val BROWSER_FILLING = "Browser filling"
    const val WHOLE_SITE = "Whole site"
    const val ORGANIZATION = "Organization"
    const val IDENTITY = "Identity"
    const val CARD_DETAILS = "Card details"
    const val NETWORK = "Network"
    const val KEY_DETAILS = "Key details"
    const val LICENCE_DETAILS = "Licence details"
    const val DOCUMENT_DETAILS = "Document details"
    const val NO_CODES = "No login has a verification code yet."
    const val NO_CODE_MATCHES = "No codes match."
    const val SEARCH_CODES = "Search codes"
    const val BACK = "Back"
    const val REVEAL = "Reveal"
    const val HIDE = "Hide"
    const val COPY = "Copy"
    const val OPEN = "Open"
    const val OPEN_WEBSITE_FAILED = "Sesame couldn't open that website."
    const val VERIFICATION_CODE = "Verification code"
    const val DETAILS = "Details"
    const val NOTES = "Notes"
    const val LEGACY_DATA = "Legacy data"
    const val CUSTOM_FIELDS = "Custom fields"
    const val COLLECTION = "Folder"
    const val LOADING = "Loading"
    const val PRESENCE_TITLE = "Confirm it's you"
    const val PRESENCE_CONFIRM = "Continue"
    const val SECRET_HIDDEN = "Hidden"
    const val SECRET_STORED = "Secret value stored"
    const val NOT_APPLICABLE = "Not applicable"
    const val ITEM_GONE = "That item is gone."
    const val CODE_UNAVAILABLE = "This secret can't make a code."
    const val SEARCH = "Search"
    const val FAVOURITES = "Favourites"
    const val RECENT = "Recently used"
    const val SHOW = "Choose what to show"
    const val ITEMS = "Items"
    const val ALL_ITEMS = "All items"
    const val FAVOURITE = "Favourite"
    const val NO_RESULTS = "No items match."
    const val NOTHING_HERE = "Nothing here yet."
    const val NO_MATCHES = "No logins match."
    const val FILTER = "Filter logins"
    const val SUGGESTED = "Suggested"
    const val OTHER_LOGINS = "Other logins"
    const val AUTOFILL = "Autofill"
    const val AUTOFILL_SELECTED = "On"
    const val AUTOFILL_NOT_SELECTED = "Off"
    const val AUTOFILL_SETTINGS = "Autofill settings"
    const val AUTOFILL_SETTINGS_UNAVAILABLE = "Open Android settings and choose Autofill there."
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
    const val GENERATOR_NEW = "New"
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
    const val GENERATOR_FAILED = "Sesame couldn't generate one. Try again."
    const val GENERATOR_VALUE = "Generated value"
    const val ADD = "Add"
    const val ADD_ITEM_TITLE = "Add an item"
    const val EDIT = "Edit"
    const val SAVE = "Save"
    const val SAVING = "Saving"
    const val DISCARD = "Discard"
    const val KEEP_EDITING = "Keep editing"
    const val DISCARD_TITLE = "Save your changes?"
    const val EDITOR_CONFLICT =
        "This item changed elsewhere. Sesame loaded the new version, so make your changes again."
    const val SECRET_STORED_HINT = "Leave it blank to keep the saved one."
    const val SECRET_REMOVE = "Remove it"
    const val SECRET_REMOVED_HINT = "Removed when you save."
    const val SECRET_KEEP = "Keep it"
    const val GENERATE = "Generate"
    const val GENERATED_NOTICE = "New password filled in."
    const val FIELD_TITLE = "Name"
    const val FIELD_TAGS = "Tags"
    const val FIELD_TAGS_HINT = "Separate with commas."
    const val FIELD_FOLDER = "Folder"
    const val NO_FOLDER = "Unfiled"
    const val FIELD_NOTES = "Notes"
    const val FIELD_WEBSITE = "Website"
    const val FIELD_MORE_WEBSITES = "Additional websites"
    const val FIELD_MORE_WEBSITES_HINT = "One address per line. Used when Browser filling is set to Whole site."
    const val FIELD_USERNAME = "Username"
    const val FIELD_EMAIL = "Email"
    const val FIELD_EMAIL_HINT = "Only if it differs from the username."
    const val FIELD_PASSWORD = "Password"
    const val FIELD_TOTP = "2FA secret"
    const val FIELD_TOTP_HINT = "Paste the setup key or otpauth:// link."
    const val SECTION_RECOVERY = "Account recovery"
    const val FIELD_NO_RECOVERY = "This site has no recovery options"
    const val FIELD_BACKUP_CODES = "Backup codes"
    const val FIELD_BACKUP_CODES_HINT = "One per line."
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
    const val FIELD_NOTE_LOCKED_HINT = "Remove the lock in the desktop app."
    const val FIELD_SSID = "Network name (SSID)"
    const val FIELD_SECURITY_TYPE = "Security type"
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
    const val NO_FOLDERS = "No folders yet. Create one in Settings."
    const val HISTORY = "History"
    const val HISTORY_EMPTY = "No earlier versions yet."
    const val HISTORY_NO_CHANGE = "No field changed"
    const val RESTORE = "Restore"
    const val RESTORE_VERSION_TITLE = "Restore this version?"
    const val RESTORE_VERSION_BODY = "Your current version stays in History."
    const val RESTORE_VERSION = "Restore this version"
    const val DELETE = "Delete"
    const val DELETE_BODY = "You can restore it from Trash for 30 days."
    const val TRASH = "Trash"
    const val TRASH_BODY = "Items are deleted for good after 30 days."
    const val TRASH_EMPTY = "Trash is empty."
    const val FOLDERS = "Folders"
    const val FOLDERS_EMPTY = "No folders yet."
    const val FOLDER_NAME = "Folder name"
    const val FOLDER_CREATE = "Create"
    const val FOLDER_DELETE_BODY = "Its items move to Unfiled."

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
        PolicyRule.TooShort -> "Use at least 12 characters."
        PolicyRule.KnownPattern ->
            "That's a common pattern. Pick another or use a passphrase."
        PolicyRule.TooWeak ->
            "Too easy to guess. Add more words or use a passphrase."
    }

    fun generatorCopied(seconds: Int) =
        "Copied. Clears in $seconds seconds."

    fun generatorStrength(strength: Strength): String = when (strength) {
        Strength.Weak -> "Weak"
        Strength.Fair -> "Fair"
        Strength.Strong -> "Strong"
        Strength.VeryStrong -> "Very strong"
    }

    fun fewer(what: String) = "$what, less"

    fun more(what: String) = "$what, more"

    fun separatorLabel(separator: Separator): String = when (separator) {
        Separator.Hyphen -> "Hyphen"
        Separator.Underscore -> "Underscore"
        Separator.Period -> "Period"
        Separator.Space -> "Space"
    }

    fun presenceBody(label: String) =
        "Enter your master password to use $label."

    fun copied(label: String) = "$label copied. Clears in 30 seconds."

    fun secondsLeft(seconds: Int) = "$seconds s"

    fun revealAction(label: String) = "$REVEAL $label"

    fun hideAction(label: String) = "$HIDE $label"

    fun copyAction(label: String) = "$COPY $label"

    fun copyMenuRow(label: String) = "$COPY ${label.lowercase()}"

    fun chooseAction(label: String) = "Choose $label"

    fun openAction(label: String) = "$OPEN $label"

    fun backupCodes(count: Int?) = if (count == null) "Backup codes" else "Backup codes ($count saved)"

    const val PASSKEY = "Passkey"

    fun passkeyAbout(otherSite: String?, created: String): String =
        if (otherSite == null) "Created $created" else "$otherSite, created $created"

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

    fun noLoginToFill(host: String?, keptToOneAddress: List<LoginSummary>): String {
        if (host == null) return NO_MATCHES
        val kept = keptToOneAddress.firstOrNull()
            ?: return "Sesame has no login saved for ${RequesterRules.displayText(host)}."
        val named = "${RequesterRules.displayText(kept.title)} is saved for another address on this site."
        return "$named To fill it here, edit it and set $BROWSER_FILLING to $WHOLE_SITE."
    }

    fun confirmTitle(username: String, appLabel: String) = "Fill $username into $appLabel?"

    fun confirmBody(packageName: String, fillsPassword: Boolean) =
        "Sends the ${if (fillsPassword) "username and password" else "username"} to $packageName."

    fun copyChoice(choice: CopyChoice): String = when (choice) {
        CopyChoice.Username -> FIELD_USERNAME
        CopyChoice.Email -> FIELD_EMAIL
        CopyChoice.Password -> FIELD_PASSWORD
        CopyChoice.Code -> VERIFICATION_CODE
    }

    fun browserFilling(choice: BrowserFilling): String = when (choice) {
        BrowserFilling.Exact -> "This address only"
        BrowserFilling.Site -> WHOLE_SITE
        BrowserFilling.Never -> "Never fill"
    }

    fun browserFillingHint(choice: BrowserFilling): String = when (choice) {
        BrowserFilling.Exact -> "The saved address and its www form."
        BrowserFilling.Site -> "Other addresses on the site too."
        BrowserFilling.Never -> "You can still copy it."
    }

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

    fun itemCount(count: Int) = "$count ${if (count == 1) "item" else "items"}"

    fun shelfLabel(kind: ItemKind?, shelf: VaultShelf?): String = when {
        shelf == VaultShelf.Favourites -> FAVOURITES
        shelf == VaultShelf.Recent -> RECENT
        kind != null -> kindFilterLabel(kind)
        else -> ALL_ITEMS
    }

    fun kindFilterLabel(kind: ItemKind): String = when (kind) {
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
            "Paste a valid setup key or otpauth:// link."
        key == "url" && reason == ValidationReason.Invalid -> "Enter a valid web address."
        key == "urls" && reason == ValidationReason.Invalid -> "Each address must start with http or https."
        reason == ValidationReason.Required -> "Enter a value for $label."
        reason == ValidationReason.TooLong -> "$label is too long."
        reason == ValidationReason.TooMany -> "$label has too many entries."
        reason == ValidationReason.Invalid -> "Check $label."
        reason == ValidationReason.Duplicate -> "$label is already used."
        reason == ValidationReason.FolderMissing -> "That folder no longer exists."
        reason == ValidationReason.KindMismatch -> "This item changed. Open it again to edit."
        reason == ValidationReason.VaultFull -> "This vault is full."
        else -> "Check $label."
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
        VaultErrorKind.UnlockFailed -> "Wrong master password."
        VaultErrorKind.InvalidInput -> "That isn't a vault Sesame can read."
        VaultErrorKind.StorageFailed -> "Sesame couldn't read or save the vault."
        VaultErrorKind.TooLarge -> "That file is over 64 MiB."
        VaultErrorKind.Locked -> "The vault is locked."
        VaultErrorKind.ItemNotFound -> "That item is gone."
        VaultErrorKind.ReleaseRefused -> "Sesame didn't fill that login. Try again."
        VaultErrorKind.TooManyPendingReleases -> "Too many requests. Wait a moment and try again."
        VaultErrorKind.PresenceRequired -> "Enter your master password to continue."
        VaultErrorKind.PresenceCooldown -> "Too many attempts. Wait a moment and try again."
        VaultErrorKind.PasswordIncorrect -> "Wrong master password."
        VaultErrorKind.DeviceKeyStale -> "Enter your master password to unlock."
        VaultErrorKind.WrongKind, VaultErrorKind.UnknownSlot -> "Sesame can't show that field."
        VaultErrorKind.EmptySlot -> "Nothing is saved in that field."
        VaultErrorKind.CodeUnavailable -> CODE_UNAVAILABLE
        VaultErrorKind.DestinationExists -> "A vault already exists on this phone."
        VaultErrorKind.PolicyFailed -> "Choose a stronger master password."
        VaultErrorKind.WrongRecoveryKit -> "Wrong recovery kit."
        VaultErrorKind.RecoveryKitRequired -> "Enter your recovery kit."
        VaultErrorKind.CurrentPasswordRequired -> "Enter your current master password."
        VaultErrorKind.SetupAlreadyComplete -> "This vault is already set up."
        VaultErrorKind.SetupNotResumable ->
            "This vault already has items, so setup can't restart."
        VaultErrorKind.Internal -> "Something went wrong. Try again."
        VaultErrorKind.RevisionConflict -> "This item changed. Open it again to edit."
        VaultErrorKind.IdTaken -> "That item already exists."
        VaultErrorKind.Validation -> "Check the fields and try again."
        VaultErrorKind.ImportUnknownFormat -> "Choose what you're importing first."
        VaultErrorKind.ImportTooLarge -> "That file is over 25 MiB."
        VaultErrorKind.ImportParseFailed ->
            "Sesame couldn't read that file. Check that you picked the right app."
        VaultErrorKind.ImportStale -> "Choose the export file again."
        VaultErrorKind.ImportVaultDamaged ->
            "Your vault file is damaged, so nothing was imported. Save a change to any item to repair it, then import again."
        VaultErrorKind.KeepassWrongPassword ->
            "That password doesn't open this database. If it also needs a key file or hardware key, remove that in KeePassXC first."
        VaultErrorKind.KeepassRefused -> "Sesame couldn't read that database."
        VaultErrorKind.BackupUnreadable -> "That isn't a backup Sesame can read."
        VaultErrorKind.BackupWrongSecret -> "Wrong password or recovery kit for this backup."
        VaultErrorKind.BackupNewerFormat ->
            "This backup needs a newer Sesame. Update the app."
        VaultErrorKind.BackupNotUpgradable ->
            "Sesame couldn't convert this older backup."
        VaultErrorKind.BackupStale -> "Choose the backup again."
        VaultErrorKind.BackupCaseMismatch -> "Something changed. Check the backup again."
        VaultErrorKind.PcVaultMismatch ->
            "That copy is from a different vault, so Sesame didn't use it."
        VaultErrorKind.SafetyCopyNotFound -> "That copy is gone."
        VaultErrorKind.RecoveryClockUnavailable -> "Sesame couldn't read the phone's clock. Try again."
        VaultErrorKind.RecoveryRequestInvalid -> "Cancel this request and start a new one."
        VaultErrorKind.RecoveryNotReady -> "Your new kit isn't ready yet."
        VaultErrorKind.VaultNewerFormat ->
            "This vault needs a newer Sesame. Update the app."
        VaultErrorKind.UpgradeNotSaved ->
            "Sesame couldn't back up your vault before updating it, so nothing changed. Try again."
        VaultErrorKind.VaultDamaged -> VAULT_DAMAGED
        VaultErrorKind.VaultUnreadable -> VAULT_UNREADABLE
        VaultErrorKind.VaultChangedOnDisk ->
            "Your vault changed outside Sesame, so nothing was saved. Lock Sesame, unlock it and try again."
    }

    fun refusalMessage(refusal: FillRefusal): String = when (refusal) {
        FillRefusal.NoPasswordField -> "This screen has no login fields."
        FillRefusal.TooComplex -> "Sesame can't read this screen."
        is FillRefusal.UnsafeRequester -> when (refusal.reason) {
            RefusalReason.OwnPackage -> "Sesame doesn't fill its own screens."
            RefusalReason.NoSigningCertificate ->
                "Sesame couldn't verify the app that's asking."
            RefusalReason.NoPackage, RefusalReason.UnknownPackage ->
                "Sesame couldn't tell which app is asking."
        }
        FillRefusal.UnknownWebsite ->
            "Sesame fills only on https websites it can identify."
        FillRefusal.NotARecognisedBrowser ->
            "Sesame doesn't recognise this browser, so it won't fill here."
        FillRefusal.BrowserSignerNotListed ->
            "This app isn't the browser it claims to be, so Sesame won't fill here."
        FillRefusal.RequesterChanged ->
            "This page changed before Sesame could fill it. Tap the field again."
    }
}
