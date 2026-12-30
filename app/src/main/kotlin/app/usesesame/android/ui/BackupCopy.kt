package app.usesesame.android.ui

import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object BackupCopy {
    const val TITLE = "Backups"
    const val STORED_HEADING = "Stored on this phone"
    const val NO_RECORD = "No record of when this copy was saved."
    const val CHANGES_HEADING = "Changes on this phone"
    const val CHANGED = "Changed since then"
    const val UNCHANGED = "Nothing since then"
    const val UNKNOWN_CHANGES = "Sesame can't tell, so it counts as changed."
    const val CREATE_HEADING = "Back up your vault"
    const val CREATE_BODY = "Your whole vault in one encrypted file."
    const val CREATE_ACTION = "Create backup"
    const val CREATING = "Creating backup"
    const val SAVED = "Backup saved."
    const val SAVE_FAILED = "Sesame couldn't write the file. Delete it if it exists and try again."
    const val REPLACE_HEADING = "Replace from backup"
    const val REPLACE_BODY = "Sesame checks the file before anything changes."
    const val CHOOSE_ACTION = "Choose a backup"
    const val OPENING = "Opening backup"
    const val PASSWORD_TITLE = "Open this backup"
    const val PASSWORD_BODY = "Use its master password or recovery kit."
    const val CHECK_ACTION = "Check backup"
    const val REVIEW_TITLE = "Check this backup"
    const val REPLACE_CONFIRM = "Replace this phone's vault"
    const val REPLACING = "Replacing the vault"
    const val CANCEL = "Cancel"
    const val SETUP_UNFINISHED = "You'll finish its recovery kit after you unlock."
    const val AFTER_REPLACE =
        "Next, unlock with the backup's master password. If that fails on a synced phone, use this phone's."
    const val SAME_VAULT = "This is a backup of this vault."
    const val OLDER = "It's older than the copy on this phone."
    const val SAME_REVISION = "It matches this phone."
    const val CHANGED_ON_PHONE =
        "Both copies changed. Replacing drops this phone's changes, but Sesame keeps a safety copy."
    const val DIFFERENT_VAULT =
        "This is a different vault, and it replaces everything here. Sesame keeps a safety copy, and Sync pauses until you join again."
    const val SAFETY_HEADING = "Safety copies"
    const val SAFETY_BODY = "Saved before your vault is replaced or imported into."
    const val NO_SAFETY_COPIES = "None yet."
    const val RESTORE = "Restore"
    const val DELETE = "Delete"
    const val KEEP = "Keep"
    const val DELETE_QUESTION = "Delete this copy? You can't undo this."
    const val TOO_LARGE = "That file is over 64 MiB, so it isn't a Sesame backup."
    const val FILE_PREFIX = "Sesame backup "
    const val FILE_EXTENSION = ".sesame"

    fun suggestedName(day: LocalDate) = "$FILE_PREFIX$day$FILE_EXTENSION"

    fun items(count: Int) = "$count ${if (count == 1) "item" else "items"}"

    fun stored(status: BackupStatus) = "${status.vaultName}, ${items(status.itemCount)}"

    fun storedSince(
        status: BackupStatus,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val at = status.baselineSetAt
        if (!status.baselineKnown || at == null) return NO_RECORD
        return "On this phone since ${dateTime(at, zone, locale)}"
    }

    fun changes(status: BackupStatus): String = when {
        !status.baselineKnown -> UNKNOWN_CHANGES
        status.changedOnPhone -> CHANGED
        else -> UNCHANGED
    }

    fun dateTime(
        seconds: ULong,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val instant = Instant.ofEpochSecond(seconds.toLong().coerceIn(0L, MAX_EPOCH_SECONDS))
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
            .withZone(zone)
            .format(instant)
    }

    fun reasonLabel(reason: String): String = when (reason) {
        "restore" -> "Before replacing"
        "import" -> "Before an import"
        "upgrade" -> "Before an update"
        "join" -> "Before joining Sync"
        else -> "Before a change"
    }

    fun safetyCopyTitle(copy: SafetyCopy) = reasonLabel(copy.reason)

    fun safetyCopyWhen(
        copy: SafetyCopy,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ) = dateTime(copy.createdAt, zone, locale)

    fun reviewHeading(inspection: BackupInspection) = inspection.vaultName

    fun reviewSummary(inspection: BackupInspection) = items(inspection.itemCount)

    fun caseMessage(inspection: BackupInspection): String = when (inspection.case) {
        ReplaceCase.SameVault -> buildString {
            append(SAME_VAULT)
            when {
                inspection.backupIsOlder -> append(' ').append(OLDER)
                inspection.backupRevision == inspection.phoneRevision -> append(' ').append(SAME_REVISION)
            }
        }
        ReplaceCase.SameVaultChangedOnPhone -> CHANGED_ON_PHONE
        ReplaceCase.DifferentVault -> DIFFERENT_VAULT
    }

    fun errorMessage(error: Throwable): String {
        val kind = (error as? VaultException)?.kind ?: VaultErrorKind.Internal
        return if (kind == VaultErrorKind.TooLarge) TOO_LARGE else Copy.errorMessage(kind)
    }

    private const val MAX_EPOCH_SECONDS = 253_402_300_799L
}
