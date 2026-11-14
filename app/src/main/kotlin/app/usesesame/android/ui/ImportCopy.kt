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
    const val INTRO =
        "Choose the app you are importing from, then its export file. Sesame reads the file on this device before it changes your vault."
    const val FORMAT_LABEL = "Import from"
    const val CHOOSE_FILE = "Choose export file"
    const val CHOOSE_FILE_HINT = "Sesame reads it on this device. Nothing is uploaded."
    const val READING = "Reading export"
    const val CHECK_TITLE = "Check this import"
    const val CHECK_HINT = "Review these details before anything is saved."
    const val ADD = "Add to vault"
    const val ADDING = "Adding to your vault"
    const val CHOOSE_ANOTHER = "Choose another file"
    const val SKIP_DUPLICATES = "Skip exact duplicates"
    const val SKIP_DUPLICATES_HINT =
        "Only logins with the same account details are skipped. Conflicts are still imported separately for review."
    const val DONE_TITLE = "Import complete"
    const val DONE = "Done"
    const val DELETE_EXPORT =
        "Exports are usually readable plaintext. After checking the import and making a Sesame backup, securely remove the export file if you no longer need it."
    const val SAFETY_COPY_KEPT =
        "Sesame kept a copy of your vault from before this import. You can find it under Settings, Backups."
    const val OPEN_ACTION = "Import from another manager"
    const val EMPTY_VAULT_ACTION = "Import from another password manager"
    const val BITWARDEN_CSV_NOTE =
        "Sesame reads only the logins in a Bitwarden CSV file, and it leaves out custom fields. The JSON export keeps those and also brings in secure notes, cards, identities and SSH keys."
    const val USE_BITWARDEN_JSON = "Use Bitwarden JSON"
    const val BITWARDEN_JSON_ID = "bitwarden-json"
    const val BITWARDEN_CSV_ID = "bitwarden-csv"
    const val DEFAULT_FORMAT_ID = BITWARDEN_JSON_ID
    const val VAULT_FULL =
        "This import would go over the vault's 64 MiB storage limit. Your saved vault has not changed."
    const val PICKER_FAILED = "Sesame could not open that file."

    fun checkHint(fileName: String) =
        if (fileName.isBlank()) CHECK_HINT else "$fileName stays on this device until you choose to add it."

    fun heading(preview: ImportPreview, authenticator: Boolean): String =
        if (authenticator) {
            val accounting = preview.accounting
            "${accounting.accepted} of ${accounting.supplied} ${plural(accounting.supplied, "code", "codes")} can be added"
        } else {
            "${preview.totalEntries} ${plural(preview.totalEntries, "login", "logins")} found"
        }

    fun previewRows(preview: ImportPreview): List<PreviewRow> = listOf(
        PreviewRow("Exact duplicates already saved", preview.exactDuplicates),
        PreviewRow("Same account, different details", preview.accountConflicts),
        PreviewRow("Possible duplicates in this file", preview.duplicateEntries),
        PreviewRow("Website address missing", preview.missingUrls),
        PreviewRow("Website address unusable", preview.invalidUrls),
        PreviewRow("No 2FA secret found", preview.noTotp),
        PreviewRow("2FA secret unusable", preview.invalidTotp),
        PreviewRow("Fields kept as Legacy data", preview.preservedLegacyFields),
        PreviewRow("Secure notes found", preview.secureNotes),
        PreviewRow("Cards found", preview.cards),
        PreviewRow("Saved identities found", preview.identities),
        PreviewRow("SSH keys found", preview.sshKeys),
        PreviewRow("Passkeys Sesame cannot store yet", preview.passkeysNotImported),
    ).filter { it.count > 0 }

    fun notes(preview: ImportPreview, authenticator: Boolean): List<PreviewNote> = buildList {
        if (preview.invalidTotp > 0 || preview.invalidUrls > 0) {
            add(
                PreviewNote(
                    "Some values could not be used.",
                    "A 2FA secret that produces no code, or an address Sesame cannot open, is left out rather than saved. Everything else is imported.",
                ),
            )
        }
        if (preview.accountConflicts > 0) {
            add(
                PreviewNote(
                    "Conflicting account details stay separate.",
                    "Imported as separate logins for review. Existing logins are never overwritten.",
                ),
            )
        }
        if (preview.preservedLegacyFields > 0) {
            add(
                PreviewNote(
                    "Extra imported fields are retained.",
                    "Sesame keeps them in Legacy data on the related login. Review them after import.",
                ),
            )
        }
        if (preview.passkeysNotImported > 0) {
            val count = preview.passkeysNotImported
            val subject = if (count == 1) "one passkey stays" else "these $count passkeys stay"
            val place = if (count == 1) "it is" else "they are"
            add(
                PreviewNote(
                    "Passkeys are left in your old manager.",
                    "Sesame has no passkey item yet, so $subject where $place. Keep that manager until Sesame can store them.",
                ),
            )
        }
        if (!authenticator) {
            add(
                PreviewNote(
                    "File attachments are not in this export.",
                    "This export format carries no attached files, so anything attached to an item stays only in your old manager. Save those files separately before you remove it.",
                ),
            )
        }
    }

    fun accountingHeading(authenticator: Boolean) =
        "What happens to each ${if (authenticator) "code" else "item"} in this file"

    fun omittedCount(accounting: ImportAccounting) = accounting.unsupported + accounting.malformed

    fun showAccounting(accounting: ImportAccounting, authenticator: Boolean) =
        authenticator || omittedCount(accounting) > 0

    fun accountingTotalLabel() = "In this file"

    fun reasonLabel(reason: ImportReason): String = when (reason) {
        ImportReason.CounterBasedCode -> "Counter-based codes (HOTP)"
        ImportReason.SteamCode -> "Steam Guard codes"
        ImportReason.UnsupportedCodeType -> "Codes of a type Sesame does not support"
        ImportReason.TransferLink -> "Transfer links, which can hold several codes each"
        ImportReason.UnsupportedItemType -> "Items of a type Sesame cannot import yet"
        ImportReason.UnsupportedAlgorithm -> "Codes that use a hash algorithm Sesame does not support"
        ImportReason.UnknownAlgorithm -> "Codes with a hash algorithm Sesame does not recognise"
        ImportReason.UnusableCode -> "Codes whose secret or settings produce no code"
        ImportReason.MissingCredentials -> "Rows with no name, username or password"
        ImportReason.UnreadableRow -> "Rows Sesame could not read"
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
        AccountingGroup(AccountingKey.Accepted, "Added to your vault", accounting.accepted, emptyList()),
        AccountingGroup(
            AccountingKey.Retained,
            "Added, with extra fields kept in Legacy data",
            accounting.retained,
            emptyList(),
        ),
        AccountingGroup(
            AccountingKey.Unsupported,
            "Not supported by Sesame yet",
            accounting.unsupported,
            reasonRows(accounting, unsupportedReasons),
        ),
        AccountingGroup(
            AccountingKey.Malformed,
            "Could not be read",
            accounting.malformed,
            reasonRows(accounting, malformedReasons),
        ),
    ).filter { it.key == AccountingKey.Accepted || it.count > 0 }

    fun keepSourceNote(accounting: ImportAccounting, authenticator: Boolean): String {
        val omitted = omittedCount(accounting)
        if (omitted == 0) return ""
        val single = omitted == 1
        val noun = if (authenticator) "code" else "item"
        val owner = if (authenticator) "authenticator" else "password manager"
        val next = if (authenticator) {
            "set ${if (single) "that code" else "those codes"} up again"
        } else {
            "saved ${if (single) "that item" else "those items"} somewhere else"
        }
        val subject = if (single) "1 $noun" else "$omitted ${noun}s"
        return "Sesame will not add $subject, so ${if (single) "it exists" else "they exist"} only in your old $owner. Keep it until you have $next."
    }

    fun resultMessage(result: ImportResult): String = buildString {
        append(result.importedEntries)
        append(' ')
        append(if (result.importedEntries == 1) "login was" else "logins were")
        append(" imported locally.")
        if (result.importedSecureNotes > 0) {
            append(' ').append(result.importedSecureNotes)
            append(" secure ").append(if (result.importedSecureNotes == 1) "note was" else "notes were")
            append(" imported too.")
        }
        if (result.importedCards > 0) {
            append(' ').append(result.importedCards).append(' ')
            append(if (result.importedCards == 1) "card was" else "cards were")
            append(" imported too.")
        }
        if (result.importedIdentities > 0) {
            append(' ').append(result.importedIdentities)
            append(" saved ").append(if (result.importedIdentities == 1) "identity was" else "identities were")
            append(" imported too.")
        }
        if (result.importedSshKeys > 0) {
            append(' ').append(result.importedSshKeys)
            append(" SSH ").append(if (result.importedSshKeys == 1) "key was" else "keys were")
            append(" imported too.")
        }
        if (result.skippedExactDuplicates > 0) {
            append(' ').append(result.skippedExactDuplicates)
            append(" exact ")
            append(if (result.skippedExactDuplicates == 1) "duplicate was" else "duplicates were")
            append(" skipped.")
        }
    }

    fun errorMessage(error: Throwable): String {
        val failure = error as? VaultException
        if (failure?.kind == VaultErrorKind.Validation && failure.reason == ValidationReason.VaultFull) {
            return VAULT_FULL
        }
        return Copy.errorMessage(failure?.kind ?: VaultErrorKind.Internal)
    }

    private fun plural(count: Int, one: String, many: String) = if (count == 1) one else many
}
