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
    const val SUMMARY_LINKED = "Server linked, not joined"
    const val SUMMARY_JOINED = "Joined to a shared vault"
    const val SUMMARY_CONFLICT = "A conflict needs a choice"
    const val SUMMARY_KEY = "A new vault key is needed"
    const val SUMMARY_ATTENTION = "Sync needs attention"

    const val LOADING = "Checking Sync setup"

    const val INTRO =
        "Sync keeps this phone in step with a vault that already syncs from a desktop, and Sesame encrypts vault data before it leaves this phone."
    const val CHOOSE_SERVER = "Where is your vault hosted?"
    const val OFFICIAL = "Sesame account"
    const val SELF_HOSTED = "Self-hosted server"
    const val ADDRESS = "Server address"
    const val ADDRESS_HINT = "Enter the address of your Sesame server, or the link it gives you."
    const val CHECK_SERVER = "Check server"
    const val CHECKING_SERVER = "Checking the server"
    const val CHECKED_SERVER = "Checked server"
    const val SERVER_NAME = "Server name"
    const val FINGERPRINT = "Server fingerprint"
    const val FINGERPRINT_HINT =
        "Compare every block with the fingerprint shown by your server. If they differ, stop."
    const val LINK_ACCOUNT = "Link account"
    const val LINKING = "Linking account"
    const val LINK_SERVER = "Link this server"
    const val LINKING_SERVER = "Linking this server"
    const val WEBSITE_CODE = "Website code"
    const val CUSTOM_CODE_HINT = "Enter the code from your server's linking page."
    const val CODE_IN_LINK_HINT = "The address already includes the code, so you can leave this empty."
    const val OFFICIAL_LINK_BODY =
        "Sign in on the Sesame website, choose Create desktop code under Connect a desktop, and enter the code it shows here. The same code links a phone."
    const val CUSTOM_LINK_BODY =
        "Check the server first, then enter the code from its linking page."

    const val LINKED_TITLE = "Server linked"
    const val LINKED_BODY =
        "This phone is linked to your account, so open Sync in the Sesame desktop app, choose Add a device, and enter the 10-character code it shows."
    const val PAIRING_CODE = "Pairing code"
    const val PAIRING_HINT = "Enter the 10-character code shown on the desktop."
    const val MASTER_PASSWORD = "Master password"
    const val MASTER_PASSWORD_HINT =
        "Sesame uses it to open the joined vault on this phone. It stays on this phone."
    const val NEW_KEY_PASSWORD_HINT = "Sesame uses it to open the new key. It stays on this phone."
    const val JOIN_REPLACES_UNKNOWN =
        "Joining replaces the items on this phone with the synced vault. Sesame first saves a copy of this phone's vault in Backups under Safety copies, and you can restore it there with your master password."
    const val JOIN = "Join Sync"
    const val WAITING_TITLE = "Waiting for the desktop"
    const val WAITING_BODY =
        "Sesame sent this phone's request. Approve this phone in the desktop app to finish joining."
    const val WAITING_NOTE = "This can take a minute. Sesame checks again every few seconds."
    const val CANCEL = "Cancel"
    const val JOINED_NOTICE = "This phone joined the synced vault."
    const val KEPT_THIS_PHONE = "Sesame kept this phone's copy and prepared it for the other devices."
    const val KEPT_OTHER_DEVICE = "Sesame kept the other device's copy on this phone."

    const val SERVER = "Server"
    const val JOINED_BODY =
        "Sesame checks after you unlock and after you save a change. A finished check does not mean every device has the same changes."
    const val LAST_CHECK = "Last Sync check from this phone"
    const val NEVER_CHECKED = "Sesame has not completed a Sync check in this session."
    const val PEER_CONFIRMED = "Another device last confirmed the vault"
    const val PEER_UNKNOWN = "No other device has confirmed the vault yet."
    const val DEVICES = "Devices in this vault"
    const val DEVICES_UNKNOWN = "Sesame counts devices on the next check."
    const val SYNC_NOW = "Sync now"
    const val SYNCING = "Checking Sync"
    const val SHOW_BACKUPS = "Recovery copies"
    const val LEAVE = "Leave Sync"
    const val LEAVE_BODY =
        "Leave Sync removes this phone from the synced vault and deletes its Sync data here. The vault stays on this phone."
    const val UNLINK = "Unlink account"
    const val UNLINK_BODY =
        "Unlink account deletes the account link and the Sync data on this phone. The vault stays here, and the other devices still list this phone until one of them removes it."
    const val LEFT = "This phone left Sync. The vault stays on this phone."
    const val UNLINKED = "The account link and Sync data were removed from this phone."

    const val CONFLICT_TITLE = "Both copies changed"
    const val CONFLICT_BODY =
        "This phone and another device both changed the vault. Choose the copy to keep."
    const val THIS_PHONE = "This phone"
    const val OTHER_DEVICE = "Other device"
    const val KEEP_THIS = "Keep this phone's copy"
    const val KEEP_OTHER = "Keep the other device's copy"
    const val CONFLICT_BACKUPS_SAVED =
        "Sesame saves both copies as recovery copies either way. You can restore one from the joined screen."
    const val BACKUPS_TITLE = "Recovery copies"
    const val BACKUPS_BODY =
        "Sesame keeps a copy of this phone's vault before a Sync download replaces it, and both copies from a conflict. It keeps the newest 12 and removes older ones. Restoring one replaces the vault on this phone, and the other devices change only on the next Sync check."
    const val NO_BACKUPS = "There are no recovery copies on this phone."
    const val BACKUP_UNOPENABLE =
        "Sesame keeps this copy, but it was made under another vault key, so it cannot be restored here."
    const val RESTORE = "Restore"
    const val RESTORE_CONFIRM = "Restore this copy"
    const val RESTORE_BODY =
        "Restoring replaces the vault on this phone with this copy. Sesame keeps a backup of the current vault first."
    const val RESTORE_CANCEL = "Keep the current vault"
    const val RESTORED =
        "The recovery copy was restored. Sync prepares this copy for the other devices on the next check."

    const val KEY_TITLE = "A device was removed"
    const val KEY_BODY =
        "Another device was removed from the synced vault, so the vault has a new key. Enter the master password to take the new key on this phone."
    const val KEY_UNFINISHED_TITLE = "Finish the key change"
    const val KEY_UNFINISHED_BODY =
        "A change of the vault key on this phone was not finished, and the new recovery kit has not been shown yet. Sesame kept the kit. Enter the master password to finish the change and see the kit."
    const val TAKE_KEY = "Take the new key"
    const val TAKING_KEY = "Taking the new key"
    const val NEW_KEY_NOTICE = "The new key is active on this phone."
    const val KIT_TITLE = "New recovery kit"
    const val KIT_BODY = "This kit replaces your old one. Save it now. Sesame will not show it again."
    const val KIT_NOT_CONFIRMED =
        "Sesame could not confirm that the kit was shown, so it keeps the kit and shows it again the next time you open Sync. Try again."
    const val SAVE_FAILED = "Sesame could not save the recovery kit file. Try again."

    const val IDENTITY_TITLE = "Sync identity lost"
    const val IDENTITY_BODY =
        "The key that protects this phone's Sync setup can no longer be read, so this phone must join Sync again."
    const val REMOVED_TITLE = "This phone was removed"
    const val REMOVED_BODY =
        "This phone is no longer approved for the synced vault, and the vault on this phone was kept."
    const val INCOMPATIBLE_TITLE = "Update Sesame"
    const val INCOMPATIBLE_BODY =
        "This version of Sesame can no longer use Sync, so update the app and try again."
    const val OFFLINE_TITLE = "Sync server not reached"
    const val OFFLINE_BODY =
        "Sesame could not reach the Sync server, so check the connection and try again."
    const val REFUSED_TITLE = "Server refused the request"
    const val REFUSED_BODY =
        "The Sync server refused the request, and nothing on this phone changed."
    const val FORK_TITLE = "Devices disagree"
    const val FORK_BODY =
        "The devices disagree about Sync history, so try again, and if it keeps happening, unlink this phone and join again."
    const val WAITING_FOR_NEW_KEY_TITLE = "Waiting for the new key"
    const val WAITING_FOR_NEW_KEY_BODY =
        "The newest synced version was saved with the old vault key. Sesame will catch up when a device with the new key syncs."
    const val TRY_LATER_TITLE = "Sync server busy"
    const val TRY_LATER_BODY =
        "The Sync server is busy right now, so nothing was sent and nothing on this phone changed."
    const val TOO_LARGE_TITLE = "Vault too large to sync"
    const val TOO_LARGE_BODY =
        "This vault is too large to sync, so nothing was sent and the vault on this phone was kept. Remove large attachments to make it smaller, then try again."
    const val LINK_ENDED_TITLE = "Link this phone again"
    const val LINK_ENDED_BODY =
        "This phone is no longer linked to your Sesame account, so Sync stopped and the vault on this phone was kept. Unlink the account, then link it again with a new one-time code."
    const val LINK_NOT_SAVED =
        "The server accepted the one-time code, but Sesame could not save the link on this phone, so nothing was kept. Get a new code and link again."
    const val SYNCED_DATA_UNOPENABLE =
        "Sesame could not open the synced data, so it did not change the vault on this phone and sent nothing. Try again later."
    const val OTHER_VAULT_TITLE = "Sync paused on this phone"
    const val OTHER_VAULT_BODY =
        "The vault on this phone is not the vault this phone joined in Sync, so Sesame stopped syncing and sent nothing. The vault on this phone stays as it is. Remove Sync and join again to sync this vault, or restore the synced vault from Backups and unlock again."
    const val OTHER_KEY_TITLE = "Sync paused on this phone"
    const val OTHER_KEY_BODY =
        "The vault on this phone is not sealed with the Sync key the other devices use, so Sesame stopped syncing and sent nothing. The vault on this phone stays as it is. Remove Sync and start again, then join with a new code. Sesame keeps this phone's vault under Safety copies in Backups when you join. Restoring that copy replaces the whole vault on this phone and does not add its items to the joined vault, and the next Sync check then replaces the vault on the other devices with that copy."
    const val KEYS_UNUSABLE_TITLE = "Sync keys cannot be used"
    const val KEYS_UNUSABLE_BODY =
        "This phone's Sync keys do not match this vault, or a test version of Sesame made them in an older format, so Sesame stopped syncing and sent nothing. The vault on this phone stays as it is. Remove Sync and start again, then join with a new code."
    const val HISTORY_NOT_KEPT_TITLE = "Missed changes cannot be checked"
    const val HISTORY_NOT_KEPT_BODY =
        "Sesame could not check the changes this phone missed, because the Sync server sent no history for them, so it applied nothing and stopped syncing on this phone. The vault on this phone stays as it is. Remove Sync and start again, then join with a new code."
    const val JOIN_OVERTAKEN_TITLE = "This join cannot finish"
    const val JOIN_OVERTAKEN_BODY =
        "Another device changed the vault key while this phone was joining, so this join cannot finish. Stop joining with the master password, then join again with a new code."
    const val STOP_JOINING = "Stop joining"
    const val STOPPING_JOIN = "Stopping"
    const val STOP_JOINING_BODY =
        "Sesame forgets the unfinished join on this phone. The vault on this phone and the link to your account stay."
    const val JOIN_STOPPED = "The unfinished join was stopped. You can join again with a new code."
    const val INTERNAL_TITLE = "Sync stopped"
    const val INTERNAL_BODY = "Sesame could not finish the Sync action, so try again."
    const val TRY_AGAIN = "Try again"
    const val RESET_SYNC = "Remove Sync and start again"
    const val LEAVE_TITLE = "Leave Sync"
    const val LEAVING = "Leaving Sync"
    const val UNLINKING = "Unlinking account"
    const val LEAVE_CONFIRM_BODY = "Enter the master password to confirm."
    const val UNLINK_TITLE = "Unlink account"

    const val PASSWORD_WRONG = "That master password is not correct."
    const val JOIN_CODE_WRONG = "The pairing code or master password is not correct. Check both and try again."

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
        return "$label has ${entries(side.entryCount)}.$whenText"
    }

    fun joinWarning(phoneItems: Int?): String? = when {
        phoneItems == null -> JOIN_REPLACES_UNKNOWN
        phoneItems <= 0 -> null
        else ->
            "Joining replaces the ${BackupCopy.items(phoneItems)} on this phone with the synced vault. Sesame first saves a copy of this phone's vault in Backups under Safety copies, and you can restore it there with your master password."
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
        seconds == 1UL -> "Sesame will check again in 1 second."
        seconds < 120UL -> "Sesame will check again in $seconds seconds."
        else -> "Sesame will check again in ${(seconds + 59UL) / 60UL} minutes."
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
        SyncErrorKind.NotConfigured -> "Link this phone to a Sync server first."
        SyncErrorKind.NotEnrolled -> "This phone is linked but has not joined a synced vault."
        SyncErrorKind.IdentityLost ->
            "The key that protects this phone's Sync setup can no longer be read, so remove Sync and join again."
        SyncErrorKind.Locked -> "The vault is locked."
        SyncErrorKind.InvalidInput -> "Some Sync input is not valid. Check the address, code and password, then try again."
        SyncErrorKind.VaultChanged -> "The vault changed while Sync was working. Try again."
        SyncErrorKind.Offline -> OFFLINE_BODY
        SyncErrorKind.ServerRefused -> REFUSED_BODY
        SyncErrorKind.Incompatible -> INCOMPATIBLE_BODY
        SyncErrorKind.Fork -> FORK_BODY
        SyncErrorKind.Cancelled -> "Sesame stopped the Sync action."
        SyncErrorKind.StorageFailed -> "Sesame could not save Sync data on this phone."
        SyncErrorKind.Internal -> INTERNAL_BODY
        SyncErrorKind.Busy -> "Sesame is already checking Sync."
        SyncErrorKind.Stale -> "The vault or Sync setup changed before Sesame finished. Check the current state and try again."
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
