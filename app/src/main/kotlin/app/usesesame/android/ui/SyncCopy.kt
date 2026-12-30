package app.usesesame.android.ui

import app.usesesame.android.sync.SyncErrorKind
import app.usesesame.android.sync.toSyncErrorKind
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictSide
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object SyncCopy {
    const val SETTINGS_ENTRY = "Sync"
    const val TITLE = "Sync"
    const val DEVICE_NAME = "Android phone"

    const val SUMMARY_NOT_LINKED = "Not set up"
    const val SUMMARY_LINKED = "Not finished"
    const val SUMMARY_JOINED = "On"
    const val SUMMARY_CONFLICT = "Choose a copy to keep"
    const val SUMMARY_KEY = "Needs your password"
    const val SUMMARY_ATTENTION = "Needs attention"

    const val LOADING = "Checking Sync setup"

    const val INTRO =
        "Keep this phone in step with your desktop. Your vault is encrypted before it leaves this phone."
    const val CHOOSE_SERVER = "Where is your vault hosted?"
    const val OFFICIAL = "Sesame account"
    const val SELF_HOSTED = "Self-hosted server"
    const val ADDRESS = "Server address"
    const val ADDRESS_HINT = "An address, or the link your server gives you."
    const val CHECK_SERVER = "Check server"
    const val CHECKING_SERVER = "Checking the server"
    const val CHECKED_SERVER = "Checked server"
    const val SERVER_NAME = "Server name"
    const val FINGERPRINT = "Server fingerprint"
    const val FINGERPRINT_HINT = "It must match the one your server shows. If not, stop."
    const val LINK_ACCOUNT = "Link account"
    const val LINKING = "Linking account"
    const val LINK_SERVER = "Link this server"
    const val LINKING_SERVER = "Linking this server"
    const val WEBSITE_CODE = "Website code"
    const val CUSTOM_CODE_HINT = "From your server's linking page."
    const val CODE_IN_LINK_HINT = "Already in the link, so you can leave this empty."
    const val OFFICIAL_LINK_BODY = "On the Sesame website, open Connect a desktop, create a code and enter it here."
    const val CUSTOM_LINK_BODY = "Check the server, then enter its code."

    const val LINKED_TITLE = "Server linked"
    const val LINKED_BODY = "In Sesame on your desktop, open Sync, choose Add a device and enter its code here."
    const val PAIRING_CODE = "Pairing code"
    const val PAIRING_HINT = "10 characters"
    const val MASTER_PASSWORD = "Master password"
    const val MASTER_PASSWORD_HINT = "It stays on this phone."
    const val NEW_KEY_PASSWORD_HINT = "It stays on this phone."
    const val JOIN_REPLACES_UNKNOWN =
        "The synced vault replaces the items on this phone. Sesame saves a safety copy in Backups first."
    const val JOIN = "Join Sync"
    const val WAITING_TITLE = "Waiting for the desktop"
    const val WAITING_BODY = "Approve this phone in Sesame on your desktop."
    const val WAITING_NOTE = "This can take a minute."
    const val CANCEL = "Cancel"
    const val JOINED_NOTICE = "This phone joined Sync."
    const val KEPT_THIS_PHONE = "Kept this phone's copy."
    const val KEPT_OTHER_DEVICE = "Kept the other device's copy."

    const val SERVER = "Server"
    const val JOINED_BODY = "Sesame checks after you unlock and after you save."
    const val LAST_CHECK = "Last check"
    const val NEVER_CHECKED = "Not checked yet"
    const val PEER_CONFIRMED = "Confirmed by another device"
    const val PEER_UNKNOWN = "Not yet"
    const val DEVICES = "Devices"
    const val DEVICES_UNKNOWN = "Counted on the next check"
    const val SYNC_NOW = "Sync now"
    const val SYNCING = "Checking Sync"
    const val SHOW_BACKUPS = "Recovery copies"
    const val LEAVE = "Leave Sync"
    const val LEAVE_BODY = "Stops syncing here. Your vault stays on this phone."
    const val UNLINK = "Unlink account"
    const val UNLINK_BODY =
        "Leaves Sync and removes the account link. Other devices list this phone until you remove it there."
    const val LEFT = "This phone left Sync. Your vault is still here."
    const val UNLINKED = "Account unlinked. Your vault is still here."

    const val CONFLICT_TITLE = "Both copies changed"
    const val CONFLICT_BODY = "Choose the one to keep."
    const val THIS_PHONE = "This phone"
    const val OTHER_DEVICE = "Other device"
    const val KEEP_THIS = "Keep this phone's copy"
    const val KEEP_OTHER = "Keep the other device's copy"
    const val CONFLICT_BACKUPS_SAVED = "Sesame saves both, so you can go back."
    const val BACKUPS_TITLE = "Recovery copies"
    const val BACKUPS_BODY =
        "Sesame keeps the newest 12. Restoring one replaces your vault here, and on other devices after the next check."
    const val NO_BACKUPS = "None yet."
    const val BACKUP_UNOPENABLE = "Made with another vault key, so it can't be restored here."
    const val RESTORE = "Restore"
    const val RESTORE_CONFIRM = "Restore this copy"
    const val RESTORE_BODY = "It replaces the vault on this phone. Sesame backs up the current one first."
    const val RESTORE_CANCEL = "Keep the current vault"
    const val RESTORED = "Copy restored. Other devices get it on the next check."

    const val KEY_TITLE = "A device was removed"
    const val KEY_BODY = "The vault has a new key. Enter your master password to use it here."
    const val KEY_UNFINISHED_TITLE = "Finish the key change"
    const val KEY_UNFINISHED_BODY = "Enter your master password to finish and see your new recovery kit."
    const val TAKE_KEY = "Take the new key"
    const val TAKING_KEY = "Taking the new key"
    const val NEW_KEY_NOTICE = "The new key is active on this phone."
    const val KIT_TITLE = "New recovery kit"
    const val KIT_BODY = "It replaces your old one. Save it now, because you see it only once."
    const val KIT_NOT_CONFIRMED =
        "Sesame couldn't confirm you saw the kit. Try again, or see it the next time you open Sync."
    const val SAVE_FAILED = "Sesame couldn't save the file. Try again."

    const val IDENTITY_TITLE = "Sync identity lost"
    const val IDENTITY_BODY = "Sesame can't read this phone's Sync setup. Remove Sync and join again."
    const val REMOVED_TITLE = "This phone was removed"
    const val REMOVED_BODY = "It no longer syncs, but your vault is still here."
    const val INCOMPATIBLE_TITLE = "Update Sesame"
    const val INCOMPATIBLE_BODY = "Sync needs a newer Sesame. Update the app and try again."
    const val OFFLINE_TITLE = "Sync server not reached"
    const val OFFLINE_BODY = "Sesame couldn't reach the server. Check your connection and try again."
    const val REFUSED_TITLE = "Server refused the request"
    const val REFUSED_BODY = "Nothing changed on this phone. Try again."
    const val FORK_TITLE = "Devices disagree"
    const val FORK_BODY =
        "Your devices disagree about what changed. Try again, or unlink this phone and join again."
    const val WAITING_FOR_NEW_KEY_TITLE = "Waiting for the new key"
    const val WAITING_FOR_NEW_KEY_BODY = "This phone catches up when a device with the new key syncs."
    const val TRY_LATER_TITLE = "Sync server busy"
    const val TRY_LATER_BODY = "The server is busy, so nothing changed. Try again later."
    const val TOO_LARGE_TITLE = "Vault too large to sync"
    const val TOO_LARGE_BODY = "This vault is too large to sync. Remove large attachments and try again."
    const val LINK_ENDED_TITLE = "Link this phone again"
    const val LINK_ENDED_BODY =
        "This phone is no longer linked to your account. Unlink it, then link again with a new code."
    const val LINK_NOT_SAVED = "Sesame couldn't save the link. Get a new code and try again."
    const val SYNCED_DATA_UNOPENABLE = "Sesame couldn't open the synced data, so nothing changed. Try again later."
    const val OTHER_VAULT_TITLE = "Sync paused on this phone"
    const val OTHER_VAULT_BODY =
        "This isn't the vault you joined in Sync. Remove Sync and join again, or restore the synced vault from Backups."
    const val OTHER_KEY_TITLE = "Sync paused on this phone"
    const val OTHER_KEY_BODY =
        "This vault's Sync key is different, so remove Sync and join again. This copy stays in Backups, but restoring it replaces the vault on every device."
    const val KEYS_UNUSABLE_TITLE = "Sync keys can't be used"
    const val KEYS_UNUSABLE_BODY =
        "This phone's Sync keys don't fit this vault. Remove Sync, then join again with a new code."
    const val HISTORY_NOT_KEPT_TITLE = "Some changes are missing"
    const val HISTORY_NOT_KEPT_BODY =
        "The server didn't send the changes this phone missed. Remove Sync, then join again with a new code."
    const val JOIN_OVERTAKEN_TITLE = "This join can't finish"
    const val JOIN_OVERTAKEN_BODY =
        "The vault key changed while this phone was joining. Stop, then join again with a new code."
    const val STOP_JOINING = "Stop joining"
    const val STOPPING_JOIN = "Stopping"
    const val STOP_JOINING_BODY = "Your vault and account link stay on this phone."
    const val JOIN_STOPPED = "Stopped. You can join again with a new code."
    const val INTERNAL_TITLE = "Sync stopped"
    const val INTERNAL_BODY = "Something went wrong. Try again."
    const val TRY_AGAIN = "Try again"
    const val RESET_SYNC = "Remove Sync and start again"
    const val LEAVE_TITLE = "Leave Sync"
    const val LEAVING = "Leaving Sync"
    const val UNLINKING = "Unlinking account"
    const val LEAVE_CONFIRM_BODY = "Enter your master password to confirm."
    const val UNLINK_TITLE = "Unlink account"

    const val PASSWORD_WRONG = "Wrong master password."
    const val JOIN_CODE_WRONG = "Wrong code or master password."

    fun lastCheck(
        at: ULong?,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = if (at == null) NEVER_CHECKED else formatSeconds(at, zone, locale)

    fun peerConfirmed(
        at: ULong?,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String = if (at == null) PEER_UNKNOWN else formatSeconds(at, zone, locale)

    fun deviceCount(count: Int): String = when {
        count <= 0 -> DEVICES_UNKNOWN
        count == 1 -> "1 device"
        else -> "$count devices"
    }

    fun entries(count: ULong): String = if (count == 1UL) "1 item" else "$count items"

    fun conflictSide(side: SyncConflictSide, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String {
        val label = side.deviceLabel.ifBlank { OTHER_DEVICE }
        val changed = side.changedAt.trim()
        val whenText = if (changed.isEmpty()) {
            ""
        } else {
            " Changed ${conflictTime(changed, zone, locale)}."
        }
        return "$label, ${entries(side.entryCount)}.$whenText"
    }

    fun joinWarning(phoneItems: Int?): String? = when {
        phoneItems == null -> JOIN_REPLACES_UNKNOWN
        phoneItems <= 0 -> null
        else ->
            "The synced vault replaces the ${BackupCopy.items(phoneItems)} on this phone. Sesame saves a safety copy in Backups first."
    }

    fun backupTitle(backup: SyncConflictBackup): String = when (backup.side) {
        "this-device" -> "This phone's copy"
        "other-device" -> "Other device's copy"
        else -> "Recovery copy"
    }

    fun backupDetail(
        backup: SyncConflictBackup,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        val at = backup.createdAt.trim().toULongOrNull()
        val whenText = if (at == null) "" else " Saved ${formatSeconds(at, zone, locale)}."
        if (!backup.readable) return "$BACKUP_UNOPENABLE$whenText"
        return "${entries(backup.entryCount).replaceFirstChar { it.uppercase() }}.$whenText"
    }

    fun groupFingerprint(value: String): String =
        value.filterNot { it.isWhitespace() }.chunked(4).joinToString(" ")

    fun problemTitle(kind: SyncProblemKind): String = when (kind) {
        SyncProblemKind.IdentityLost -> IDENTITY_TITLE
        SyncProblemKind.Removed -> REMOVED_TITLE
        SyncProblemKind.Incompatible -> INCOMPATIBLE_TITLE
        SyncProblemKind.Offline -> OFFLINE_TITLE
        SyncProblemKind.ServerRefused -> REFUSED_TITLE
        SyncProblemKind.Fork -> FORK_TITLE
        SyncProblemKind.Internal -> INTERNAL_TITLE
        SyncProblemKind.TryLater -> TRY_LATER_TITLE
        SyncProblemKind.TooLarge -> TOO_LARGE_TITLE
        SyncProblemKind.LinkEnded -> LINK_ENDED_TITLE
        SyncProblemKind.OtherVault -> OTHER_VAULT_TITLE
        SyncProblemKind.OtherKey -> OTHER_KEY_TITLE
        SyncProblemKind.KeysUnusable -> KEYS_UNUSABLE_TITLE
        SyncProblemKind.HistoryNotKept -> HISTORY_NOT_KEPT_TITLE
        SyncProblemKind.JoinOvertaken -> JOIN_OVERTAKEN_TITLE
        SyncProblemKind.WaitingForNewKey -> WAITING_FOR_NEW_KEY_TITLE
    }

    fun problemBody(kind: SyncProblemKind): String = when (kind) {
        SyncProblemKind.IdentityLost -> IDENTITY_BODY
        SyncProblemKind.Removed -> REMOVED_BODY
        SyncProblemKind.Incompatible -> INCOMPATIBLE_BODY
        SyncProblemKind.Offline -> OFFLINE_BODY
        SyncProblemKind.ServerRefused -> REFUSED_BODY
        SyncProblemKind.Fork -> FORK_BODY
        SyncProblemKind.Internal -> INTERNAL_BODY
        SyncProblemKind.TryLater -> TRY_LATER_BODY
        SyncProblemKind.TooLarge -> TOO_LARGE_BODY
        SyncProblemKind.LinkEnded -> LINK_ENDED_BODY
        SyncProblemKind.OtherVault -> OTHER_VAULT_BODY
        SyncProblemKind.OtherKey -> OTHER_KEY_BODY
        SyncProblemKind.KeysUnusable -> KEYS_UNUSABLE_BODY
        SyncProblemKind.HistoryNotKept -> HISTORY_NOT_KEPT_BODY
        SyncProblemKind.JoinOvertaken -> JOIN_OVERTAKEN_BODY
        SyncProblemKind.WaitingForNewKey -> WAITING_FOR_NEW_KEY_BODY
    }

    fun retryIn(seconds: ULong?): String? = when {
        seconds == null -> null
        seconds == 1UL -> "Checks again in 1 second."
        seconds < 120UL -> "Checks again in $seconds seconds."
        else -> "Checks again in ${(seconds + 59UL) / 60UL} minutes."
    }

    fun problemAction(kind: SyncProblemKind): String = when (kind) {
        SyncProblemKind.IdentityLost,
        SyncProblemKind.Removed,
        SyncProblemKind.OtherVault,
        SyncProblemKind.OtherKey,
        SyncProblemKind.KeysUnusable,
        SyncProblemKind.HistoryNotKept,
        -> RESET_SYNC
        SyncProblemKind.JoinOvertaken -> STOP_JOINING
        else -> TRY_AGAIN
    }

    fun errorMessage(error: Throwable): String = when (error.toSyncErrorKind()) {
        SyncErrorKind.NotConfigured -> "Link this phone first."
        SyncErrorKind.NotEnrolled -> "This phone hasn't joined a vault yet."
        SyncErrorKind.IdentityLost -> IDENTITY_BODY
        SyncErrorKind.Locked -> "The vault is locked."
        SyncErrorKind.InvalidInput -> "Check the address, code and password."
        SyncErrorKind.VaultChanged -> "The vault changed. Try again."
        SyncErrorKind.Offline -> OFFLINE_BODY
        SyncErrorKind.ServerRefused -> "The server refused this. $REFUSED_BODY"
        SyncErrorKind.Incompatible -> INCOMPATIBLE_BODY
        SyncErrorKind.Fork -> FORK_BODY
        SyncErrorKind.Cancelled -> "Stopped."
        SyncErrorKind.StorageFailed -> "Sesame couldn't save Sync data."
        SyncErrorKind.Internal -> INTERNAL_BODY
        SyncErrorKind.Busy -> "Sesame is already checking Sync."
        SyncErrorKind.Stale -> "Something changed. Check it and try again."
        SyncErrorKind.TryLater -> TRY_LATER_BODY
        SyncErrorKind.TooLarge -> TOO_LARGE_BODY
        SyncErrorKind.LinkEnded -> LINK_ENDED_BODY
        SyncErrorKind.LinkNotSaved -> LINK_NOT_SAVED
        SyncErrorKind.OtherVault -> OTHER_VAULT_BODY
        SyncErrorKind.KeyChangeUnfinished -> KEY_UNFINISHED_BODY
        SyncErrorKind.OtherKey -> OTHER_KEY_BODY
        SyncErrorKind.SyncedDataUnopenable -> SYNCED_DATA_UNOPENABLE
        SyncErrorKind.KeysUnusable -> KEYS_UNUSABLE_BODY
        SyncErrorKind.HistoryNotKept -> HISTORY_NOT_KEPT_BODY
        SyncErrorKind.JoinOvertaken -> JOIN_OVERTAKEN_BODY
    }

    fun joinError(error: Throwable): String =
        if (error.toSyncErrorKind() == SyncErrorKind.InvalidInput) JOIN_CODE_WRONG else errorMessage(error)

    private fun conflictTime(
        value: String,
        zone: ZoneId,
        locale: Locale,
    ): String = runCatching {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
            .withZone(zone)
            .format(Instant.parse(value))
    }.getOrElse { value }

    private fun formatSeconds(
        at: ULong,
        zone: ZoneId,
        locale: Locale,
    ): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(locale)
        .withZone(zone)
        .format(Instant.ofEpochSecond(at.toLong()))
}
