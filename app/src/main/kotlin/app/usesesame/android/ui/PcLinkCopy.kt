package app.usesesame.android.ui

import app.usesesame.android.pclink.PcLinkBrokenReason
import app.usesesame.android.pclink.PcLinkErrorKind
import app.usesesame.android.pclink.PcLinkException
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object PcLinkCopy {
    const val SETTINGS_ENTRY = "PC link"
    const val TITLE = "PC link"
    const val NOT_LINKED = "Not linked"
    const val BROKEN = "Link needs attention"
    const val PENDING = "Link setup not finished"
    const val LOADING = "Checking the saved link"

    fun linked(vaultName: String) = "Linked to $vaultName"

    const val INTRO = "Get a copy of your vault from a PC on the same Wi-Fi, without Sync."
    const val FIND_PC = "Find a PC on this network"
    const val FINDING = "Looking for PCs"
    const val ENTER_ADDRESS = "Enter address manually"
    const val NO_PCS = "No PC found. Open the pairing window on the PC, or enter its address."
    const val DISCOVERY_FAILED = "Sesame couldn't search this network. Enter the address instead."
    const val SELECT_PC = "Choose a PC"
    const val LINK_THIS_PC = "Link this PC"
    const val CONTINUE = "Continue"
    const val BACK = "Back"
    const val CANCEL = "Cancel"
    const val ADDRESS_TITLE = "PC address"
    const val ADDRESS_BODY = "Enter the address and port shown on the PC."
    const val HOST = "Local IP address"
    const val PORT = "Port"
    const val DESKTOP_FINGERPRINT = "PC fingerprint"
    const val DESKTOP_FINGERPRINT_HINT = "It must match the one on the PC. If not, stop."
    const val PHONE_FINGERPRINT = "This phone's fingerprint"
    const val PHONE_FINGERPRINT_HINT = "If the PC shows the same one, confirm this phone there."
    const val PHONE_NAME = "Phone name"
    const val PHONE_NAME_DEFAULT = "Android phone"
    const val PAIRING_CODE = "Pairing code"
    const val PAIRING_CODE_HINT = "10 characters, shown on the PC"
    const val WAITING_TITLE = "Waiting for your PC"
    const val WAITING_BODY = "Confirm this phone on the PC to finish."
    const val WAITING_EXPIRES = "The pairing window closes in"
    const val PAIRING_REJECTED = "The PC didn't approve this phone. Start again."
    const val PAIRING_EXPIRED = "The pairing window closed. Start again."
    const val PAIRING_SAVED = "This phone is linked."
    const val PENDING_TITLE = "Finish linking"
    const val PENDING_BODY = "The PC hasn't confirmed yet. Keep its pairing window open and try again."
    const val FINISH_LINKING = "Finish linking"
    const val DISCARD_LINK = "Discard this link"

    const val LINKED_TITLE = "Remembered PC"
    const val LINKED_BODY = "Nothing on this phone is replaced until you confirm."
    const val GET_LATEST = "Get latest from PC"
    const val GETTING_LATEST = "Fetching from PC"
    const val LAST_RETRIEVED = "Last copy received"
    const val NEVER_RETRIEVED = "None yet"
    const val LINKED_VAULT = "PC vault"
    const val LINK_ID = "Link identifier"
    const val CHANGE_ADDRESS = "Change PC address"
    const val UPDATE_ADDRESS = "Use this address"
    const val FORGET = "Forget this PC"
    const val REVOKE_AND_FORGET = "Remove from PC and forget"
    const val FORGET_BODY = "Removes the link from this phone. Your vault stays."
    const val REVOKE_BODY = "Also asks the PC to remove this phone."
    const val FORGOT_LOCAL = "Link removed from this phone."
    const val FORGOT_REMOTE = "Link removed on both devices."
    const val FORGOT_REMOTE_UNCONFIRMED = "Removed here, but the PC didn't confirm. Remove this phone there too."
    const val FORGET_INCOMPLETE = "Sesame couldn't fully remove the link. Try again."
    const val BROKEN_TITLE = "This link can't be used"
    const val BROKEN_BODY = "Forget it, then link the PC again."
    const val BROKEN_FORGET = "Forget this broken link"
    const val CHANGE_ADDRESS_TITLE = "Change PC address"
    const val CHANGE_ADDRESS_BODY = "It must be the same PC."
    const val ADDRESS_SAVED = "Address updated."

    const val SNAPSHOT_TITLE = "Open this copy"
    const val SNAPSHOT_BODY = "Use the master password for the PC's vault."
    const val SNAPSHOT_FIRST_TITLE = "Import from your PC"
    const val CHECK_SNAPSHOT = "Check copy"
    const val IMPORT_FIRST = "Import this vault"
    const val CHECKING = "Checking copy"
    const val IMPORTING = "Importing vault"
    const val REVIEW_TITLE = "Check this copy"
    const val REVIEW_BODY = "Nothing has changed yet."
    const val REPLACE_CONFIRM = "Replace this phone's vault"
    const val REPLACING = "Replacing the vault"
    const val FIRST_IMPORT_DONE = "Vault imported."
    const val REPLACED = "Vault replaced. Unlock it with the PC's master password."
    const val CANDIDATE_GONE = "That copy is gone. Get it from the PC again."
    const val RETRIEVAL_TIME_NOT_SAVED = "The copy arrived, but Sesame couldn't save the time."

    fun groupFingerprint(value: String): String =
        value.filterNot { it.isWhitespace() }.chunked(4).joinToString(" ")

    fun lastRetrieved(
        at: Long?,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        if (at == null) return NEVER_RETRIEVED
        val instant = Instant.ofEpochMilli(at)
        return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
            .withZone(zone)
            .format(instant)
    }

    fun broken(reason: PcLinkBrokenReason): String = when (reason) {
        PcLinkBrokenReason.MissingRecord -> "Part of the saved link is missing."
        PcLinkBrokenReason.MissingKey -> "The key that protects the saved link is missing."
        PcLinkBrokenReason.InvalidatedKey -> "The key that protects the saved link is gone."
        PcLinkBrokenReason.Tampered -> "The saved link is damaged or was changed."
        PcLinkBrokenReason.UnsupportedVersion -> "The saved link uses a newer version of Sesame."
        PcLinkBrokenReason.Incomplete -> "The saved link is incomplete."
    }

    fun errorMessage(error: Throwable): String = when (error) {
        is PcLinkException -> when (error.kind) {
            PcLinkErrorKind.InvalidEndpoint -> "Enter a local IP address and a port from 1 to 65535."
            PcLinkErrorKind.PublicEndpoint ->
                "Use an address on your local network."
            PcLinkErrorKind.InvalidPin ->
                "Enter all 64 characters of the PC fingerprint."
            PcLinkErrorKind.InvalidCode -> "Enter the 10-character code shown on the PC."
            PcLinkErrorKind.InvalidLabel -> "Use a name of up to 64 characters."
            PcLinkErrorKind.DiscoveryUnavailable -> DISCOVERY_FAILED
            PcLinkErrorKind.PcNotFound ->
                "Sesame couldn't find that PC. Check that it's on and on the same network."
            PcLinkErrorKind.Unreachable ->
                "Sesame couldn't reach the PC. It may be asleep, off or blocked."
            PcLinkErrorKind.TlsFailed ->
                "Sesame couldn't verify the PC. Check that it's on and the fingerprint is right."
            PcLinkErrorKind.PinMismatch ->
                "The PC's fingerprint doesn't match, so Sesame sent nothing."
            PcLinkErrorKind.PcLocked -> "Unlock the vault on the PC and try again."
            PcLinkErrorKind.PcUnavailable -> "The PC isn't ready. Try again."
            PcLinkErrorKind.PcDenied -> "The PC refused this link. It may be removed there."
            PcLinkErrorKind.PcRevoked -> "This link was removed on the PC. Link it again."
            PcLinkErrorKind.LinkExpired -> "The pairing window closed. Start again."
            PcLinkErrorKind.LinkRateLimited -> "Too many attempts. Wait a moment and try again."
            PcLinkErrorKind.WrongVault ->
                "That copy is from a different vault, so Sesame didn't use it."
            PcLinkErrorKind.InvalidState ->
                "The PC can't do that right now. Try again."
            PcLinkErrorKind.MalformedResponse ->
                "Sesame couldn't verify the PC's answer, so nothing changed."
            PcLinkErrorKind.ResponseTooLarge ->
                "The PC's answer was too large, so nothing changed."
            PcLinkErrorKind.SnapshotTooLarge ->
                "That copy is over 64 MiB, so Sesame didn't keep it."
            PcLinkErrorKind.SnapshotTruncated ->
                "The transfer stopped early. Try again."
            PcLinkErrorKind.SnapshotInvalid ->
                "The PC didn't send a valid vault. Try again."
            PcLinkErrorKind.LinkMissing -> "This phone has no PC link."
            PcLinkErrorKind.LinkBroken -> "The link is damaged. Forget it and link the PC again."
            PcLinkErrorKind.LinkStorageFailed -> "Sesame couldn't save the link."
            PcLinkErrorKind.KeyInvalidated ->
                "This phone's link key is gone. Link the PC again."
            PcLinkErrorKind.StaleAuthority ->
                "Something changed, so Sesame stopped. Try again."
            PcLinkErrorKind.VaultLocked -> "The vault is locked."
            PcLinkErrorKind.DestinationExists -> "A vault already exists on this phone."
            PcLinkErrorKind.CommitPending ->
                "The PC hasn't confirmed the link yet. Finish linking."
            PcLinkErrorKind.Cancelled -> "Stopped."
            PcLinkErrorKind.UnsupportedVersion ->
                "Update Sesame on both devices, then link again."
        }
        is VaultException -> when (error.kind) {
            VaultErrorKind.PcVaultMismatch ->
                "That copy is from a different vault, so Sesame didn't use it."
            else -> Copy.errorMessage(error.kind)
        }
        else -> Copy.errorMessage(VaultErrorKind.Internal)
    }
}
