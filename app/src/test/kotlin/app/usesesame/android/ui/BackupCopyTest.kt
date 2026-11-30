package app.usesesame.android.ui

import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class BackupCopyTest {
    private fun inspection(
        case: ReplaceCase,
        backupIsOlder: Boolean = false,
        backupRevision: ULong = 5UL,
        phoneRevision: ULong = 5UL,
    ) = BackupInspection(
        token = "fictional-token",
        vaultName = "Example vault",
        itemCount = 4,
        loginCount = 2,
        backupRevision = backupRevision,
        phoneRevision = phoneRevision,
        sameVault = case != ReplaceCase.DifferentVault,
        changedOnPhone = case == ReplaceCase.SameVaultChangedOnPhone,
        backupIsOlder = backupIsOlder,
        setupComplete = true,
        case = case,
    )

    private fun status(known: Boolean = true, changed: Boolean = false, at: ULong? = 1_700_000_000UL) =
        BackupStatus("Example vault", 5UL, 4, changed, known, at)

    @Test
    fun theSuggestedNameCarriesTheDate() {
        assertEquals("Sesame backup 2026-11-02.sesame", BackupCopy.suggestedName(LocalDate.of(2026, 11, 2)))
    }

    @Test
    fun storedLineNamesTheVaultAndCountsItems() {
        assertEquals("Example vault, 4 items", BackupCopy.stored(status()))
        assertEquals("Example vault, 1 item", BackupCopy.stored(BackupStatus("Example vault", 1UL, 1, false, true, null)))
    }

    @Test
    fun theStoredDateIsLocalOrTheMissingRecordIsSaid() {
        val utc = BackupCopy.storedSince(status(), ZoneId.of("UTC"), Locale.UK)
        val tokyo = BackupCopy.storedSince(status(), ZoneId.of("Asia/Tokyo"), Locale.UK)
        assertTrue(utc.startsWith("Imported, created or last replaced on "))
        assertTrue(utc != tokyo)
        assertEquals(BackupCopy.NO_RECORD, BackupCopy.storedSince(status(known = false, at = null)))
        assertEquals(BackupCopy.NO_RECORD, BackupCopy.storedSince(status(known = true, at = null)))
    }

    @Test
    fun anUnknownBaselineIsTreatedAsChangedAndSaid() {
        assertEquals(BackupCopy.UNKNOWN_CHANGES, BackupCopy.changes(status(known = false, changed = true, at = null)))
        assertEquals(BackupCopy.CHANGED, BackupCopy.changes(status(changed = true)))
        assertEquals(BackupCopy.UNCHANGED, BackupCopy.changes(status()))
        assertTrue(BackupCopy.UNKNOWN_CHANGES.contains("cannot tell"))
        assertTrue(BackupCopy.UNKNOWN_CHANGES.contains("treats it as changed"))
    }

    @Test
    fun theSameVaultCaseSaysWhetherTheBackupIsOlderOrEqual() {
        val plain = BackupCopy.caseMessage(inspection(ReplaceCase.SameVault, backupRevision = 6UL))
        assertEquals(BackupCopy.SAME_VAULT, plain)
        val older = BackupCopy.caseMessage(inspection(ReplaceCase.SameVault, backupIsOlder = true, backupRevision = 3UL))
        assertTrue(older.startsWith(BackupCopy.SAME_VAULT))
        assertTrue(older.contains("older than the phone's copy"))
        val equal = BackupCopy.caseMessage(inspection(ReplaceCase.SameVault))
        assertTrue(equal.contains(BackupCopy.SAME_REVISION))
    }

    @Test
    fun theForkAndDifferentVaultCasesSayWhatReplacingDoes() {
        val fork = BackupCopy.caseMessage(inspection(ReplaceCase.SameVaultChangedOnPhone))
        assertTrue(fork.contains("fork"))
        assertTrue(fork.contains("Both copies changed"))
        assertTrue(fork.contains("drops the phone's changes"))
        assertTrue(fork.contains("safety copy"))
        val other = BackupCopy.caseMessage(inspection(ReplaceCase.DifferentVault))
        assertTrue(other.contains("different vault"))
        assertTrue(other.contains("swaps the whole vault"))
        assertTrue(other.contains("safety copy"))
    }

    @Test
    fun noCaseEverSaysUpToDate() {
        ReplaceCase.entries.forEach { case ->
            listOf(true, false).forEach { older ->
                assertFalse(BackupCopy.caseMessage(inspection(case, backupIsOlder = older)).contains("Up to date", ignoreCase = true))
            }
        }
    }

    @Test
    fun safetyCopyReasonsAreInWords() {
        assertEquals("Before replacing from a backup", BackupCopy.reasonLabel("restore"))
        assertEquals("Before an import", BackupCopy.reasonLabel("import"))
        assertEquals("Before the vault format upgrade", BackupCopy.reasonLabel("upgrade"))
        assertEquals("Before joining Sync", BackupCopy.reasonLabel("join"))
        assertEquals("Before a change", BackupCopy.reasonLabel("migration"))
        val copy = SafetyCopy("sesame-before-restore-1.sesame", "restore", 1_700_000_000UL, 10UL)
        assertEquals("Before replacing from a backup", BackupCopy.safetyCopyTitle(copy))
    }

    @Test
    fun aBackupOverTheLimitHasItsOwnMessageAndOtherKindsUseTheSharedOnes() {
        assertEquals(BackupCopy.TOO_LARGE, BackupCopy.errorMessage(VaultException(VaultErrorKind.TooLarge)))
        assertEquals(
            Copy.errorMessage(VaultErrorKind.BackupStale),
            BackupCopy.errorMessage(VaultException(VaultErrorKind.BackupStale)),
        )
        assertEquals(Copy.errorMessage(VaultErrorKind.Internal), BackupCopy.errorMessage(IllegalStateException()))
    }

    @Test
    fun theBackupCopyHasNoDashesOrExclamationMarks() {
        listOf(
            BackupCopy.CREATE_BODY, BackupCopy.REPLACE_BODY, BackupCopy.PASSWORD_BODY, BackupCopy.SAFETY_PASSWORD_BODY,
            BackupCopy.SETUP_UNFINISHED, BackupCopy.AFTER_REPLACE, BackupCopy.SAME_VAULT, BackupCopy.OLDER,
            BackupCopy.SAME_REVISION, BackupCopy.CHANGED_ON_PHONE, BackupCopy.DIFFERENT_VAULT, BackupCopy.SAFETY_BODY,
            BackupCopy.DELETE_QUESTION, BackupCopy.TOO_LARGE, BackupCopy.SAVE_FAILED, BackupCopy.UNKNOWN_CHANGES,
            BackupCopy.NO_RECORD, ImportCopy.SAFETY_COPY_KEPT,
        ).forEach {
            assertTrue(it.endsWith("."))
            assertFalse(it.contains("—") || it.contains("–") || it.contains("!"))
        }
    }
}
