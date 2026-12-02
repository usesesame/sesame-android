package app.usesesame.android.ui

import app.usesesame.android.sync.SyncErrorKind
import app.usesesame.android.sync.SyncException
import app.usesesame.android.sync.toSyncErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictSide
import java.time.ZoneOffset
import java.util.Locale

class SyncCopyTest {
    private fun plain(text: String) {
        assertTrue(text, text.endsWith("."))
        withoutForbiddenPunctuation(text)
    }

    private fun withoutForbiddenPunctuation(text: String) {
        assertTrue(text, text.isNotBlank())
        assertFalse(text, text.contains("!"))
        assertFalse(text, text.contains("\u2014") || text.contains("\u2013"))
        assertFalse(text, text.contains("(") || text.contains(")"))
    }

    @Test
    fun everySyncErrorHasAPlainSentence() {
        SyncErrorKind.entries.forEach { kind ->
            plain(SyncCopy.errorMessage(SyncException(kind)))
        }
    }

    @Test
    fun everyProblemStateHasPlainCopyAndAnAction() {
        SyncProblemKind.entries.forEach { kind ->
            withoutForbiddenPunctuation(SyncCopy.problemTitle(kind))
            plain(SyncCopy.problemBody(kind))
            withoutForbiddenPunctuation(SyncCopy.problemAction(kind))
        }
    }

    @Test
    fun theNewFailuresKeepTheVaultAndSayWhatToDo() {
        assertTrue(SyncCopy.TRY_LATER_BODY.contains("nothing on this phone changed"))
        assertTrue(SyncCopy.TOO_LARGE_BODY.contains("Remove large attachments"))
        assertTrue(SyncCopy.LINK_ENDED_BODY.contains("new one-time code"))
        assertEquals(null, SyncCopy.retryIn(null))
        assertEquals("Sesame will check again in 1 second.", SyncCopy.retryIn(1UL))
        assertEquals("Sesame will check again in 30 seconds.", SyncCopy.retryIn(30UL))
        assertEquals("Sesame will check again in 5 minutes.", SyncCopy.retryIn(300UL))
        listOf(1UL, 30UL, 119UL, 120UL, 300UL).forEach { plain(SyncCopy.retryIn(it)!!) }
    }

    @Test
    fun theNewRustFailuresMapToTheirOwnKinds() {
        assertEquals(SyncErrorKind.TryLater, uniffi.sesame_mobile.SyncFailure.TryLater().toSyncErrorKind())
        assertEquals(SyncErrorKind.TooLarge, uniffi.sesame_mobile.SyncFailure.TooLarge().toSyncErrorKind())
        assertEquals(SyncErrorKind.LinkEnded, uniffi.sesame_mobile.SyncFailure.LinkEnded().toSyncErrorKind())
        assertEquals(SyncErrorKind.LinkNotSaved, uniffi.sesame_mobile.SyncFailure.LinkNotSaved().toSyncErrorKind())
        assertEquals(SyncErrorKind.OtherVault, uniffi.sesame_mobile.SyncFailure.OtherVault().toSyncErrorKind())
        assertEquals(SyncErrorKind.OtherKey, uniffi.sesame_mobile.SyncFailure.OtherKey().toSyncErrorKind())
    }

    @Test
    fun aVaultWithAnotherKeySaysNothingWasSentAndHowToKeepItsItems() {
        assertEquals(SyncCopy.RESET_SYNC, SyncCopy.problemAction(SyncProblemKind.OtherKey))
        assertEquals(SyncCopy.OTHER_KEY_TITLE, SyncCopy.problemTitle(SyncProblemKind.OtherKey))
        assertEquals(SyncCopy.OTHER_KEY_BODY, SyncCopy.problemBody(SyncProblemKind.OtherKey))
        assertTrue(SyncCopy.OTHER_KEY_BODY.contains("sent nothing"))
        assertTrue(SyncCopy.OTHER_KEY_BODY.contains(SyncCopy.RESET_SYNC))
        assertTrue(SyncCopy.OTHER_KEY_BODY.contains("Safety copies in Backups"))
        assertEquals(SyncCopy.OTHER_KEY_BODY, SyncCopy.errorMessage(uniffi.sesame_mobile.SyncFailure.OtherKey()))
        plain(SyncCopy.OTHER_KEY_BODY)
    }

    @Test
    fun anUnfinishedKeyChangeSaysTheKitWasKeptAndHowToSeeIt() {
        assertEquals(
            SyncErrorKind.KeyChangeUnfinished,
            uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished().toSyncErrorKind(),
        )
        assertEquals(
            SyncCopy.KEY_UNFINISHED_BODY,
            SyncCopy.errorMessage(uniffi.sesame_mobile.SyncFailure.KeyChangeUnfinished()),
        )
        assertTrue(SyncCopy.KEY_UNFINISHED_BODY.contains("kept the kit"))
        assertTrue(SyncCopy.KEY_UNFINISHED_BODY.contains("master password"))
        plain(SyncCopy.KEY_UNFINISHED_BODY)
        withoutForbiddenPunctuation(SyncCopy.KEY_UNFINISHED_TITLE)
    }

    @Test
    fun aPausedPhoneSaysNothingWasSentAndHowToSyncAgain() {
        assertEquals(SyncCopy.RESET_SYNC, SyncCopy.problemAction(SyncProblemKind.OtherVault))
        assertTrue(SyncCopy.OTHER_VAULT_BODY.contains("sent nothing"))
        assertTrue(SyncCopy.OTHER_VAULT_BODY.contains("Remove Sync and join again"))
        assertEquals(SyncCopy.OTHER_VAULT_BODY, SyncCopy.errorMessage(uniffi.sesame_mobile.SyncFailure.OtherVault()))
        plain(SyncCopy.OTHER_VAULT_BODY)
        assertTrue(BackupCopy.DIFFERENT_VAULT.contains("Sync pauses on this phone"))
        plain(BackupCopy.DIFFERENT_VAULT)
    }

    @Test
    fun syncedDataThatCannotBeOpenedHasItsOwnKindAndIsNotCalledASaveFailure() {
        val failure = uniffi.sesame_mobile.SyncFailure.SyncedDataUnopenable()
        assertEquals(SyncErrorKind.SyncedDataUnopenable, failure.toSyncErrorKind())
        val message = SyncCopy.errorMessage(failure)
        assertEquals(SyncCopy.SYNCED_DATA_UNOPENABLE, message)
        assertTrue(message.contains("could not open the synced data"))
        assertTrue(message.contains("did not change the vault"))
        assertFalse(message == SyncCopy.errorMessage(uniffi.sesame_mobile.SyncFailure.StorageFailed()))
        assertFalse(message.contains("save", ignoreCase = true))
        plain(message)
    }

    @Test
    fun aLinkThatWasNotSavedSaysTheCodeIsUsedAndNothingWasKept() {
        val message = SyncCopy.errorMessage(uniffi.sesame_mobile.SyncFailure.LinkNotSaved())
        assertEquals(SyncCopy.LINK_NOT_SAVED, message)
        assertTrue(message.contains("accepted the one-time code"))
        assertTrue(message.contains("nothing was kept"))
        assertFalse(message.contains("remove Sync", ignoreCase = true))
        plain(message)
    }

    @Test
    fun theLastCheckIsNeverCalledSyncedOrUpToDate() {
        val never = SyncCopy.lastCheck(null)
        assertTrue(never.contains("has not completed"))
        assertFalse(never.contains("Synced", ignoreCase = true))
        assertFalse(never.contains("Up to date", ignoreCase = true))

        val at = SyncCopy.lastCheck(1_793_880_000UL, ZoneOffset.UTC, Locale.US)
        assertTrue(at.isNotEmpty())
        assertFalse(at.contains("Synced", ignoreCase = true))
        assertFalse(at.contains("Up to date", ignoreCase = true))
    }

    @Test
    fun peerConfirmationAndDeviceCountNeverGuess() {
        assertEquals(SyncCopy.PEER_UNKNOWN, SyncCopy.peerConfirmed(null))
        assertEquals(SyncCopy.DEVICES_UNKNOWN, SyncCopy.deviceCount(0))
        assertEquals("1 device", SyncCopy.deviceCount(1))
        assertEquals("3 devices", SyncCopy.deviceCount(3))
        assertEquals("1 item", SyncCopy.entries(1UL))
        assertEquals("4 items", SyncCopy.entries(4UL))
    }

    @Test
    fun fingerprintsAreGroupedForComparisonWithoutChangingTheValue() {
        val grouped = SyncCopy.groupFingerprint("9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32")
        assertEquals(79, grouped.length)
        assertEquals(16, grouped.split(" ").size)
        assertEquals(grouped, SyncCopy.groupFingerprint(grouped))
    }

    @Test
    fun conflictSidesShowItemsAndTimeWithoutRevisionJargon() {
        val side = SyncConflictSide("Work desktop", 11UL, "2026-11-13T09:20:00Z", 23UL)
        val text = SyncCopy.conflictSide(side, ZoneOffset.UTC, Locale.US)
        assertTrue(text.startsWith("Work desktop"))
        assertFalse(text.contains("revision", ignoreCase = true))
        assertTrue(text.contains("23 items"))
        assertTrue(text.contains("Changed"))
        plain(text)
    }

    @Test
    fun aConflictSideWithoutATimeDoesNotLeaveAnEmptyClaim() {
        val side = SyncConflictSide("This device", 7UL, "", 4UL)
        val text = SyncCopy.conflictSide(side, ZoneOffset.UTC, Locale.US)
        assertFalse(text.contains("Changed"))
        assertEquals("This device has 4 items.", text)
    }

    @Test
    fun conflictBackupsAreNamedBySide() {
        val thisPhone = SyncConflictBackup("a.sesame", "this-device", 7UL, 4UL, "1793880000", true)
        val other = SyncConflictBackup("b.sesame", "other-device", 6UL, 3UL, "1793870000", true)
        assertEquals("This phone's copy", SyncCopy.backupTitle(thisPhone))
        assertEquals("Other device's copy", SyncCopy.backupTitle(other))
        assertTrue(SyncCopy.backupDetail(thisPhone, ZoneOffset.UTC, Locale.US).contains("4 items"))
    }

    @Test
    fun aCopyThisVaultKeyCannotOpenSaysSoInsteadOfAnItemCount() {
        val unopenable = SyncConflictBackup("c.sesame", "this-device", 4UL, 0UL, "1793880000", false)
        val detail = SyncCopy.backupDetail(unopenable, ZoneOffset.UTC, Locale.US)
        assertTrue(detail.startsWith(SyncCopy.BACKUP_UNOPENABLE))
        assertTrue(detail.contains("Saved"))
        assertFalse(detail.contains("0 items"))
        assertEquals("This phone's copy", SyncCopy.backupTitle(unopenable))
        val unnamed = SyncConflictBackup("d.sesame", "", 0UL, 0UL, "", false)
        assertEquals("Recovery copy", SyncCopy.backupTitle(unnamed))
        assertEquals(SyncCopy.BACKUP_UNOPENABLE, SyncCopy.backupDetail(unnamed))
        plain(SyncCopy.BACKUP_UNOPENABLE)
    }

    @Test
    fun theJoinWarningSaysWhatIsReplacedAndWhereTheCopyIs() {
        val one = SyncCopy.joinWarning(1)!!
        assertTrue(one.startsWith("Joining replaces the 1 item on this phone with the synced vault."))
        val many = SyncCopy.joinWarning(3)!!
        assertTrue(many.startsWith("Joining replaces the 3 items on this phone with the synced vault."))
        listOf(one, many, SyncCopy.JOIN_REPLACES_UNKNOWN).forEach { text ->
            assertTrue(text.contains("in ${BackupCopy.TITLE} under ${BackupCopy.SAFETY_HEADING}"))
            assertTrue(text.contains("master password"))
            plain(text)
        }
        assertNull(SyncCopy.joinWarning(0))
        assertEquals(SyncCopy.JOIN_REPLACES_UNKNOWN, SyncCopy.joinWarning(null))
    }

    @Test
    fun theOtherKeyTextSaysARestoreReplacesTheWholeVault() {
        listOf(
            SyncCopy.problemBody(SyncProblemKind.OtherKey),
            SyncCopy.errorMessage(SyncException(SyncErrorKind.OtherKey)),
        ).forEach { text ->
            plain(text)
            assertTrue(text, text.contains("replaces the whole vault on this phone"))
            assertTrue(text, text.contains("does not add its items to the joined vault"))
            assertTrue(text, text.contains("replaces the vault on the other devices"))
            assertFalse(text, text.contains("brings its items back"))
        }
    }

    @Test
    fun theUnconfirmedKitMessageIsPlainAndSaysTheKitComesBack() {
        plain(SyncCopy.KIT_NOT_CONFIRMED)
        assertTrue(SyncCopy.KIT_NOT_CONFIRMED.contains("shows it again"))
    }

    @Test
    fun everyScreenTitleIsPlain() {
        listOf(
            SyncCopy.TITLE,
            SyncCopy.LINKED_TITLE,
            SyncCopy.WAITING_TITLE,
            SyncCopy.CONFLICT_TITLE,
            SyncCopy.KEY_TITLE,
            SyncCopy.KIT_TITLE,
            SyncCopy.BACKUPS_TITLE,
            SyncCopy.LEAVE_TITLE,
            SyncCopy.UNLINK_TITLE,
        ).forEach(::withoutForbiddenPunctuation)
    }

    @Test
    fun aCorrectableCodeErrorIsNotReportedAsAnInternalFailure() {
        val error = SyncException(SyncErrorKind.InvalidInput)
        assertEquals(SyncCopy.JOIN_CODE_WRONG, SyncCopy.joinError(error))
        assertEquals(SyncErrorKind.InvalidInput, error.toSyncErrorKind())
    }

    @Test
    fun unusableKeysAndMissingHistorySayNothingWasAppliedAndHowToStartAgain() {
        for (kind in listOf(SyncProblemKind.KeysUnusable, SyncProblemKind.HistoryNotKept)) {
            assertEquals(SyncCopy.RESET_SYNC, SyncCopy.problemAction(kind))
            assertTrue(SyncCopy.problemBody(kind).contains("stopped syncing"))
            assertTrue(SyncCopy.problemBody(kind).contains("join with a new code"))
        }
        assertFalse(SyncCopy.problemBody(SyncProblemKind.HistoryNotKept).contains("disagree"))
        assertEquals(SyncCopy.STOP_JOINING, SyncCopy.problemAction(SyncProblemKind.JoinOvertaken))
    }

    @Test
    fun theNewSyncFailuresMapToTheirOwnKinds() {
        assertEquals(SyncErrorKind.KeysUnusable, uniffi.sesame_mobile.SyncFailure.KeysUnusable().toSyncErrorKind())
        assertEquals(SyncErrorKind.HistoryNotKept, uniffi.sesame_mobile.SyncFailure.HistoryNotKept().toSyncErrorKind())
        assertEquals(SyncErrorKind.JoinOvertaken, uniffi.sesame_mobile.SyncFailure.JoinOvertaken().toSyncErrorKind())
    }

    @Test
    fun theRecoveryCopiesTextSaysWhenCopiesAreKeptAndHowMany() {
        assertTrue(SyncCopy.BACKUPS_BODY.contains("before a Sync download replaces it"))
        assertTrue(SyncCopy.BACKUPS_BODY.contains("both copies from a conflict"))
        assertTrue(SyncCopy.BACKUPS_BODY.contains("newest 12"))
    }
}
