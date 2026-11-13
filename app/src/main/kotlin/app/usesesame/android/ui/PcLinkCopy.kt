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
    const val FIRST_SETUP_TITLE = "Set up from a PC"
    const val NOT_LINKED = "Not linked"
    const val BROKEN = "Link needs attention"
    const val PENDING = "Link setup not finished"
    const val LOADING = "Checking the saved link"

    fun linked(vaultName: String) = "Linked to $vaultName"

    const val INTRO =
        "Link this phone to a PC on the same Wi-Fi or local network. You can then fetch an encrypted snapshot without turning on Sync."
    const val INTRO_FIRST =
        "Link this phone to a PC on the same Wi-Fi or local network and import the first copy of its vault."
    const val FIND_PC = "Find a PC on this network"
    const val FINDING = "Looking for PCs"
    const val ENTER_ADDRESS = "Enter address manually"
    const val NO_PCS =
        "No PC was found. Check that the PC app is running with the pairing window open, or enter its local address."
    const val DISCOVERY_FAILED = "Sesame could not search this network. Enter the PC address manually."
    const val SELECT_PC = "Choose a PC"
    const val LINK_THIS_PC = "Link this PC"
    const val CONTINUE = "Continue"
    const val BACK = "Back"
    const val CANCEL = "Cancel"
    const val ADDRESS_TITLE = "PC address"
    const val ADDRESS_BODY =
        "Enter the local address and pairing port shown on the PC. Sesame only connects to private local addresses."
    const val HOST = "Local IP address"
    const val PORT = "Port"
    const val DESKTOP_FINGERPRINT = "Desktop certificate fingerprint"
    const val DESKTOP_FINGERPRINT_HINT =
        "Compare every block with the fingerprint shown on the PC. If they differ, stop."
    const val PHONE_FINGERPRINT = "This phone's public key fingerprint"
    const val PHONE_FINGERPRINT_HINT =
        "Compare every block with the phone fingerprint shown on the PC, then confirm this phone there."
    const val PHONE_NAME = "Phone name"
    const val PHONE_NAME_DEFAULT = "Android phone"
    const val PAIRING_CODE = "Pairing code"
    const val PAIRING_CODE_HINT = "Enter the 10-character code shown on the PC."
    const val WAITING_TITLE = "Waiting for your PC"
    const val WAITING_BODY =
        "Sesame sent this phone's public key. Confirm this phone on the PC to finish linking."
    const val WAITING_EXPIRES = "The pairing window closes in"
    const val PAIRING_REJECTED = "The PC did not approve this phone. Start linking again."
    const val PAIRING_EXPIRED = "The pairing window closed. Start linking again."
    const val PAIRING_SAVED = "This phone is linked to the PC."
    const val PENDING_TITLE = "Finish linking"
    const val PENDING_BODY =
        "The PC issued this phone a certificate, but Sesame did not receive the final confirmation. Try again while the PC still has the pairing window open."
    const val FINISH_LINKING = "Finish linking"
    const val DISCARD_LINK = "Discard this link"

    const val LINKED_TITLE = "Remembered PC"
    const val LINKED_BODY =
        "This phone can fetch an encrypted snapshot from the remembered PC. A download does not replace the vault on this phone."
    const val GET_LATEST = "Get latest from PC"
    const val GETTING_LATEST = "Fetching from PC"
    const val LAST_RETRIEVED = "Last authenticated retrieval"
    const val NEVER_RETRIEVED = "Sesame has not authenticated a snapshot from this PC yet."
    const val LAST_RETRIEVED_HINT =
        "This is when Sesame last authenticated a snapshot. It does not mean the phone vault is up to date."
    const val LINKED_VAULT = "PC vault"
    const val LINK_ID = "Link identifier"
    const val CHANGE_ADDRESS = "Change PC address"
    const val UPDATE_ADDRESS = "Use this address"
    const val FORGET = "Forget this PC"
    const val REVOKE_AND_FORGET = "Remove from PC and forget"
    const val FORGET_BODY =
        "Forget removes the saved link and its keys from this phone. It does not change the vault."
    const val REVOKE_BODY =
        "Sesame first asks the PC to remove this phone, then forgets the link here. If the PC cannot be reached, the link is still forgotten here but remote removal is not confirmed."
    const val FORGOT_LOCAL = "Sesame forgot this PC on this phone."
    const val FORGOT_REMOTE = "Sesame removed this phone from the PC and forgot the link here."
    const val FORGOT_REMOTE_UNCONFIRMED =
        "Sesame forgot this PC on this phone. It could not confirm removal from the PC."
    const val FORGET_INCOMPLETE =
        "Sesame could not fully remove the link from this phone. Try again."
    const val BROKEN_TITLE = "This link cannot be used"
    const val BROKEN_BODY =
        "Sesame keeps the saved link visible instead of treating it as missing. Forget it and link the PC again."
    const val BROKEN_FORGET = "Forget this broken link"
    const val CHANGE_ADDRESS_TITLE = "Change PC address"
    const val CHANGE_ADDRESS_BODY =
        "The address is only a routing hint. The saved desktop fingerprint still decides which PC Sesame trusts."
    const val ADDRESS_SAVED = "The PC address was updated. The saved fingerprint did not change."

    const val SNAPSHOT_TITLE = "Open this snapshot"
    const val SNAPSHOT_BODY =
        "Enter the master password for the snapshot from the PC. Sesame checks it before showing the vault details."
    const val SNAPSHOT_FIRST_TITLE = "Import the first copy"
    const val SNAPSHOT_FIRST_BODY =
        "Enter the master password for the snapshot from the PC. Sesame checks the vault and imports it. This phone must not already have a vault."
    const val CHECK_SNAPSHOT = "Check snapshot"
    const val IMPORT_FIRST = "Import this vault"
    const val CHECKING = "Checking snapshot"
    const val IMPORTING = "Importing vault"
    const val REVIEW_TITLE = "Check this snapshot"
    const val REVIEW_BODY =
        "The snapshot is authenticated. Review what replacing does before anything on this phone changes."
    const val REPLACE_CONFIRM = "Replace this phone's vault"
    const val REPLACING = "Replacing the vault"
    const val FIRST_IMPORT_DONE = "The vault was imported from the PC."
    const val REPLACED = "The vault was replaced from the PC. Unlock it with the snapshot's master password."
    const val DOWNLOAD_ONLY =
        "Downloading only stages a private candidate. Sesame does not import or replace anything until you authenticate it."
    const val CANDIDATE_GONE = "The staged snapshot was removed. Fetch it from the PC again."
    const val RETRIEVAL_TIME_NOT_SAVED =
        "Sesame authenticated the snapshot but could not save the retrieval time on this phone."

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
        PcLinkBrokenReason.InvalidatedKey -> "The key that protects the saved link is no longer available."
        PcLinkBrokenReason.Tampered -> "The saved link is damaged or was changed."
        PcLinkBrokenReason.UnsupportedVersion -> "The saved link uses a newer version of Sesame."
        PcLinkBrokenReason.Incomplete -> "The saved link is incomplete."
    }

    fun errorMessage(error: Throwable): String = when (error) {
        is PcLinkException -> when (error.kind) {
            PcLinkErrorKind.InvalidEndpoint -> "Enter a local IP address and a port from 1 to 65535."
            PcLinkErrorKind.PublicEndpoint ->
                "Use a private local address. Public, multicast and unspecified addresses are not allowed."
            PcLinkErrorKind.InvalidPin ->
                "The desktop fingerprint must be 64 lowercase hexadecimal characters."
            PcLinkErrorKind.InvalidCode -> "Enter the 10-character code shown on the PC."
            PcLinkErrorKind.InvalidLabel -> "Give this phone a name of up to 64 characters."
            PcLinkErrorKind.DiscoveryUnavailable -> DISCOVERY_FAILED
            PcLinkErrorKind.PcNotFound ->
                "Sesame could not find that PC or link. Check that the PC is running and on the same network."
            PcLinkErrorKind.Unreachable ->
                "Sesame could not reach the PC. It may be asleep, off, or blocked on this network."
            PcLinkErrorKind.TlsFailed ->
                "Sesame could not make a trusted connection to the PC. Check that the PC is running and the fingerprint is correct."
            PcLinkErrorKind.PinMismatch ->
                "The PC certificate does not match the saved fingerprint. Sesame did not send the request."
            PcLinkErrorKind.PcLocked -> "The PC vault is locked. Unlock it on the PC and try again."
            PcLinkErrorKind.PcUnavailable -> "The PC is not ready to share a snapshot. Try again."
            PcLinkErrorKind.PcDenied -> "The PC refused this link. It may have been removed on the PC."
            PcLinkErrorKind.PcRevoked -> "The PC says this link was removed. Link the PC again."
            PcLinkErrorKind.LinkExpired -> "The pairing window closed. Start linking again."
            PcLinkErrorKind.LinkRateLimited -> "Too many attempts. Wait a moment and try again."
            PcLinkErrorKind.WrongVault ->
                "That snapshot is for a different vault than the link remembers. Sesame did not use it."
            PcLinkErrorKind.InvalidState ->
                "The PC is not in a state that allows this request. Try again."
            PcLinkErrorKind.MalformedResponse ->
                "The PC sent a response Sesame could not verify. Nothing was changed."
            PcLinkErrorKind.ResponseTooLarge ->
                "The PC sent a response larger than Sesame accepts. Nothing was changed."
            PcLinkErrorKind.SnapshotTooLarge ->
                "That snapshot is larger than 64 MiB, so Sesame did not keep it."
            PcLinkErrorKind.SnapshotTruncated ->
                "The transfer stopped before the snapshot was complete. Sesame deleted it."
            PcLinkErrorKind.SnapshotInvalid ->
                "The PC did not send a valid vault snapshot. Sesame deleted it."
            PcLinkErrorKind.LinkMissing -> "This phone has no usable PC link."
            PcLinkErrorKind.LinkBroken -> "The saved PC link is damaged. Forget it and link the PC again."
            PcLinkErrorKind.LinkStorageFailed -> "Sesame could not save the PC link on this phone."
            PcLinkErrorKind.KeyInvalidated ->
                "The phone's link key is no longer available. Link the PC again."
            PcLinkErrorKind.StaleAuthority ->
                "The link or vault changed before Sesame could finish. Nothing was changed."
            PcLinkErrorKind.VaultLocked -> "The vault is locked."
            PcLinkErrorKind.DestinationExists -> "A vault already exists on this phone."
            PcLinkErrorKind.CommitPending ->
                "The PC has not confirmed the link yet. Try to finish linking."
            PcLinkErrorKind.Cancelled -> "Sesame stopped the transfer."
            PcLinkErrorKind.UnsupportedVersion ->
                "This PC uses a link version Sesame does not support."
        }
        is VaultException -> when (error.kind) {
            VaultErrorKind.PcVaultMismatch ->
                "This snapshot belongs to a different vault than the PC link remembers. Sesame did not use it."
            else -> Copy.errorMessage(error.kind)
        }
        else -> Copy.errorMessage(VaultErrorKind.Internal)
    }
}
