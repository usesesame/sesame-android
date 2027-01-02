package app.usesesame.android.ui

import app.usesesame.android.vault.ImportAccounting
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportReason
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

class AccountingReason(val label: String, val count: Int)

class AccountingGroup(
    val key: AccountingKey,
    val label: String,
    val count: Int,
    val reasons: List<AccountingReason>,
)

enum class AccountingKey { Accepted, Retained, Unsupported, Malformed }

class PreviewRow(val label: String, val count: Int)

class PreviewNote(val title: String, val body: String)

object ImportCopy {
    const val TITLE = "Import from another manager"
    const val INTRO = "Pick the app you're moving from, then its export file."
    const val FORMAT_LABEL = "Import from"
    const val CHOOSE_FILE = "Choose export file"
    const val CHOOSE_FILE_HINT = "Nothing is uploaded."
    const val READING = "Reading export"
    const val CHECK_TITLE = "Check this import"
    const val CHECK_HINT = "Nothing is saved yet."
    const val ADD = "Add to vault"
    const val ADDING = "Adding to your vault"
    const val CHOOSE_ANOTHER = "Choose another file"
    const val SKIP_DUPLICATES = "Skip exact duplicates"
    const val SKIP_DUPLICATES_HINT = "Logins that differ are still added."
    const val DONE_TITLE = "Import complete"
    const val DONE = "Done"
    const val DELETE_EXPORT = "The export file is usually not encrypted. Delete it after you check the import."
    const val SAFETY_COPY_KEPT = "Your vault from before this is in Backups."
    const val OPEN_ACTION = "Import from another manager"
    const val EMPTY_VAULT_ACTION = "Import from another password manager"
    const val BITWARDEN_CSV_NOTE =
        "CSV brings only logins. JSON also brings custom fields, notes, cards, identities and SSH keys."
    const val KEEPASS_CSV_NOTE =
        "KeePassXC's CSV export leaves out attachments, passkeys and tags. Its database brings them."
    const val USE_KEEPASS_DATABASE = "Use KeePassXC"
    const val KEEPASS_DATABASE_ID = "keepass-kdbx"
    const val KEEPASS_CSV_ID = "keepass-csv"
    const val CHOOSE_DATABASE = "Choose database"
    const val OPEN_DATABASE_TITLE = "Open your database"
    const val DATABASE_PASSWORD = "Database password"
    const val DATABASE_PASSWORD_MISSING = "Enter the database password."
    const val LEFT = "You left Sesame, so nothing was added. Choose the file again."
    const val OPEN_DATABASE = "Open database"
    const val OPENING_DATABASE = "Opening database"
    const val USE_BITWARDEN_JSON = "Use Bitwarden JSON"
    const val BITWARDEN_JSON_ID = "bitwarden-json"
    const val BITWARDEN_CSV_ID = "bitwarden-csv"
    const val DEFAULT_FORMAT_ID = BITWARDEN_JSON_ID
    const val VAULT_FULL = "This import would go over the 64 MiB limit, so nothing changed."
    const val PICKER_FAILED = "Sesame couldn't open that file."

    fun heading(preview: ImportPreview, authenticator: Boolean): String =
        if (authenticator) {
            val accounting = preview.accounting
            "${accounting.accepted} of ${accounting.supplied} ${plural(accounting.supplied, "code", "codes")} can be added"
        } else {
            "${preview.totalEntries} ${plural(preview.totalEntries, "login", "logins")} found"
        }

    fun previewRows(preview: ImportPreview): List<PreviewRow> = listOf(
        PreviewRow("Possible matches in your vault", preview.alreadySaved),
        PreviewRow("Repeated in this file", preview.duplicateEntries),
        PreviewRow("No website", preview.missingUrls),
        PreviewRow("Unusable website", preview.invalidUrls),
        PreviewRow("No 2FA secret", preview.noTotp),
        PreviewRow("Unusable 2FA secret", preview.invalidTotp),
        PreviewRow("Extra fields kept", preview.preservedLegacyFields),
        PreviewRow("Notes", preview.secureNotes),
        PreviewRow("Cards", preview.cards),
        PreviewRow("Identities", preview.identities),
        PreviewRow("SSH keys", preview.sshKeys),
        PreviewRow("Documents", preview.documents),
        PreviewRow("Possible document matches", preview.documentsAlreadySaved),
        PreviewRow("Passkeys left out", preview.passkeysNotImported),
    ).filter { it.count > 0 }

    fun notes(preview: ImportPreview, formatId: String, authenticator: Boolean): List<PreviewNote> = buildList {
        val database = formatId == KEEPASS_DATABASE_ID
        if (preview.codesKeptHidden > 0) {
            val count = preview.codesKeptHidden
            add(
                PreviewNote(
                    "${counted(count, "secret for 2FA makes", "secrets for 2FA make")} no code here",
                    if (count == 1) "It's kept as a hidden field." else "They're kept as hidden fields.",
                ),
            )
        }
        if (preview.invalidUrls > 0 && (database || formatId == KEEPASS_CSV_ID)) {
            add(PreviewNote("Some websites can't be used", "Those addresses are left out."))
        } else if (preview.invalidTotp > 0 || preview.invalidUrls > 0) {
            add(PreviewNote("Some values can't be used", "Broken 2FA secrets and addresses are left out."))
        }
        if (preview.alreadySaved + preview.documentsAlreadySaved > 0) {
            add(PreviewNote("Some of this may already be in your vault", "Nothing is overwritten."))
        }
        if (preview.passkeysNotImported > 0) {
            val one = preview.passkeysNotImported == 1
            add(
                if (database) {
                    PreviewNote(
                        "Some passkeys don't work in Sesame",
                        "Keep KeePassXC until you have made ${if (one) "a new one" else "new ones"}.",
                    )
                } else {
                    PreviewNote(
                        "Passkeys can't be imported yet",
                        "Keep your old manager for ${if (one) "this one" else "these"}.",
                    )
                },
            )
        }
        if (preview.partsNotImported > 0) {
            val count = preview.partsNotImported
            add(
                PreviewNote(
                    "${counted(count, "attached file or field is", "attached files or fields are")} left out",
                    "Save ${if (count == 1) "it" else "them"} from KeePassXC separately.",
                ),
            )
        }
        if (preview.referencesNotFollowed > 0) {
            val count = preview.referencesNotFollowed
            add(
                PreviewNote(
                    "${counted(count, "field points", "fields point")} to another login",
                    "Copy ${if (count == 1) "its value" else "their values"} from KeePassXC.",
                ),
            )
        }
        if (database) {
            add(PreviewNote("Groups become folders", "A group inside another gets both names, such as Home/Bank."))
            add(
                PreviewNote(
                    "Deleted and expired logins come in too",
                    "Logins from the recycle bin go into a folder with its name.",
                ),
            )
            add(PreviewNote("Older versions stay in KeePassXC", "Only the current version of each login is added."))
        } else if (!authenticator) {
            add(
                PreviewNote(
                    "Attachments aren't in this export",
                    "Save them from your old manager before you remove it.",
                ),
            )
        }
    }

    const val ACCOUNTING_HEADING = "What gets added"

    fun omittedCount(accounting: ImportAccounting) = accounting.unsupported + accounting.malformed

    fun showAccounting(accounting: ImportAccounting, authenticator: Boolean) =
        authenticator || omittedCount(accounting) > 0

    fun accountingTotalLabel() = "In this file"

    fun reasonLabel(reason: ImportReason): String = when (reason) {
        ImportReason.CounterBasedCode -> "Counter-based codes (HOTP)"
        ImportReason.SteamCode -> "Steam Guard codes"
        ImportReason.UnsupportedCodeType -> "Unsupported code types"
        ImportReason.TransferLink -> "Transfer links"
        ImportReason.UnsupportedItemType -> "Unsupported item types"
        ImportReason.UnsupportedAlgorithm -> "Unsupported code algorithms"
        ImportReason.UnknownAlgorithm -> "Unknown code algorithms"
        ImportReason.UnusableCode -> "Secrets that make no code"
        ImportReason.MissingCredentials -> "Rows with no name, username or password"
        ImportReason.UnreadableRow -> "Unreadable rows"
    }

    private val unsupportedReasons = listOf(
        ImportReason.CounterBasedCode,
        ImportReason.SteamCode,
        ImportReason.UnsupportedCodeType,
        ImportReason.TransferLink,
        ImportReason.UnsupportedItemType,
        ImportReason.UnsupportedAlgorithm,
    )

    private val malformedReasons = listOf(
        ImportReason.UnknownAlgorithm,
        ImportReason.UnusableCode,
        ImportReason.MissingCredentials,
        ImportReason.UnreadableRow,
    )

    private fun reasonRows(accounting: ImportAccounting, order: List<ImportReason>) =
        order.mapNotNull { reason ->
            val count = accounting.reasons.filter { it.reason == reason }.sumOf { it.count }
            if (count > 0) AccountingReason(reasonLabel(reason), count) else null
        }

    fun accountingGroups(accounting: ImportAccounting): List<AccountingGroup> = listOf(
        AccountingGroup(AccountingKey.Accepted, "Added", accounting.accepted, emptyList()),
        AccountingGroup(
            AccountingKey.Retained,
            "Added with extra fields",
            accounting.retained,
            emptyList(),
        ),
        AccountingGroup(
            AccountingKey.Unsupported,
            "Not supported yet",
            accounting.unsupported,
            reasonRows(accounting, unsupportedReasons),
        ),
        AccountingGroup(
            AccountingKey.Malformed,
            "Unreadable",
            accounting.malformed,
            reasonRows(accounting, malformedReasons),
        ),
    ).filter { it.key == AccountingKey.Accepted || it.count > 0 }

    fun keepSourceNote(accounting: ImportAccounting, authenticator: Boolean): String {
        val omitted = omittedCount(accounting)
        if (omitted == 0) return ""
        val noun = if (authenticator) "code" else "item"
        val left = if (omitted == 1) "1 $noun" else "$omitted ${noun}s"
        val owner = if (authenticator) "authenticator" else "password manager"
        val moved = if (authenticator) "set up again" else "saved elsewhere"
        return "$left won't be added. Keep your old $owner until ${if (omitted == 1) "it is" else "they are"} $moved."
    }

    fun resultMessage(result: ImportResult): String {
        val added = listOfNotNull(
            counted(result.importedEntries, "login", "logins"),
            result.importedSecureNotes.takeIf { it > 0 }?.let { counted(it, "note", "notes") },
            result.importedCards.takeIf { it > 0 }?.let { counted(it, "card", "cards") },
            result.importedIdentities.takeIf { it > 0 }?.let { counted(it, "identity", "identities") },
            result.importedSshKeys.takeIf { it > 0 }?.let { counted(it, "SSH key", "SSH keys") },
            result.importedDocuments.takeIf { it > 0 }?.let { counted(it, "document", "documents") },
        )
        val list = if (added.size == 1) added.single() else "${added.dropLast(1).joinToString(", ")} and ${added.last()}"
        val skipped = result.skippedExactDuplicates
        return if (skipped == 0) "Added $list." else "Added $list. Skipped ${counted(skipped, "duplicate", "duplicates")}."
    }

    fun errorMessage(error: Throwable): String {
        val failure = error as? VaultException
        if (failure?.kind == VaultErrorKind.Validation && failure.reason == ValidationReason.VaultFull) {
            return VAULT_FULL
        }
        return failure?.explanation ?: Copy.errorMessage(failure?.kind ?: VaultErrorKind.Internal)
    }

    private fun counted(count: Int, one: String, many: String) = "$count ${plural(count, one, many)}"

    private fun plural(count: Int, one: String, many: String) = if (count == 1) one else many
}
