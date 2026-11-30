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
    const val OPEN_ACTION = "Backups"
    const val STORED_HEADING = "Stored on this phone"
    const val NO_RECORD =
        "Sesame has no record of when this copy was imported, created or last replaced."
    const val CHANGES_HEADING = "Changes on this phone"
    const val CHANGED = "This vault has changed on this phone since then."
    const val UNCHANGED = "This vault has not changed on this phone since then."
    const val UNKNOWN_CHANGES =
        "Sesame cannot tell whether this vault changed since then, so it treats it as changed."
    const val CREATE_HEADING = "Create encrypted backup"
    const val CREATE_BODY =
        "The file is encrypted with your master password and holds the whole vault. Keep it somewhere you control."
    const val CREATE_ACTION = "Create encrypted backup"
    const val CREATING = "Creating backup"
    const val SAVED = "Backup saved."
    const val SAVE_FAILED =
        "Sesame could not write the backup file. If the file was created, delete it and try again."
    const val REPLACE_HEADING = "Replace from backup"
    const val REPLACE_BODY =
        "Choose a Sesame backup to replace the vault on this phone. Sesame reads the file in memory and checks it before anything changes."
    const val REPLACE_ACTION = "Replace from backup"
    const val OPENING = "Opening backup"
    const val PASSWORD_TITLE = "Open this backup"
    const val PASSWORD_BODY =
        "Enter the master password for this backup. The backup's recovery kit works too."
    const val SAFETY_PASSWORD_BODY =
        "Enter the master password for this safety copy. Its recovery kit works too."
    const val CHECK_ACTION = "Check backup"
    const val REVIEW_TITLE = "Check this backup"
    const val REPLACE_CONFIRM = "Replace this phone's vault"
    const val REPLACING = "Replacing the vault"
    const val CANCEL = "Cancel"
    const val SETUP_UNFINISHED =
        "This backup's recovery kit setup is not finished. Sesame will ask you to finish it after you unlock."
    const val AFTER_REPLACE =
        "Sesame locks when the vault is replaced. Unlock it with the backup's master password. If this phone syncs this vault and the backup was made under an older Sync key, Sesame keeps this phone's master password and recovery kit, so unlock with this phone's master password instead."
    const val SAME_VAULT = "This backup is of this vault, and this phone has no changes since its copy was stored."
    const val OLDER = "The backup is older than the phone's copy, so replacing goes back to an earlier state."
    const val SAME_REVISION = "It matches the phone's copy."
    const val CHANGED_ON_PHONE =
        "This backup may be a fork of this vault. Both copies changed, and replacing drops the phone's changes from the vault. Sesame keeps the phone's copy as a safety copy."
    const val DIFFERENT_VAULT =
        "This is a different vault. Replacing swaps the whole vault on this phone, and Sesame keeps the phone's copy as a safety copy. If this phone syncs a vault, Sync pauses on this phone and sends nothing until you remove Sync and join again."
    const val SAFETY_HEADING = "Safety copies"
    const val SAFETY_BODY =
        "Sesame keeps a copy of the vault here before it is replaced or imported over. Restore one to go back to it."
    const val NO_SAFETY_COPIES = "There are no safety copies on this phone."
    const val RESTORE = "Restore"
    const val DELETE = "Delete"
    const val KEEP = "Keep"
    const val DELETE_QUESTION = "Delete this safety copy? You cannot get it back."
    const val TOO_LARGE = "That file is larger than 64 MiB, so it cannot be a Sesame backup."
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
        return "Imported, created or last replaced on ${dateTime(at, zone, locale)}."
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
        "restore" -> "Before replacing from a backup"
        "import" -> "Before an import"
        "upgrade" -> "Before the vault format upgrade"
        "join" -> "Before joining Sync"
        else -> "Before a change"
    }

    fun safetyCopyTitle(copy: SafetyCopy) = reasonLabel(copy.reason)

    fun safetyCopyWhen(
        copy: SafetyCopy,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ) = dateTime(copy.createdAt, zone, locale)

    fun passwordBody(safetyCopy: Boolean) = if (safetyCopy) SAFETY_PASSWORD_BODY else PASSWORD_BODY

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
