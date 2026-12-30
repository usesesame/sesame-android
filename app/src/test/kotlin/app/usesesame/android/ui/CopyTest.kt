package app.usesesame.android.ui

import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.clipboard.CLIPBOARD_CLEAR_MS
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CopyTest {
    @Test
    fun everyErrorKindHasAPlainSentence() {
        VaultErrorKind.entries.forEach {
            val message = Copy.errorMessage(it)
            assertTrue(message.endsWith("."))
            assertFalse(message.contains("!"))
        }
    }

    @Test
    fun aNewerVaultAndAFailedUpgradeSayNothingChanged() {
        assertTrue(Copy.errorMessage(VaultErrorKind.VaultNewerFormat).contains("Update the app"))
        assertTrue(Copy.errorMessage(VaultErrorKind.UpgradeNotSaved).contains("nothing changed"))
    }

    @Test
    fun aVaultChangedOutsideSesameSaysNothingWasSavedAndWhatToDo() {
        val message = Copy.errorMessage(VaultErrorKind.VaultChangedOnDisk)
        assertTrue(message.contains("nothing was saved"))
        assertTrue(message.contains("Lock Sesame, unlock it"))
    }

    @Test
    fun aDamagedVaultSaysSoAndClaimsOnlyWhatSesameKnows() {
        val message = Copy.errorMessage(VaultErrorKind.VaultDamaged)
        assertEquals(Copy.VAULT_DAMAGED, message)
        assertTrue(message.contains("can't open this vault file"))
        assertTrue(message.contains("don't clear Sesame's storage"))
        assertFalse(message == Copy.errorMessage(VaultErrorKind.UnlockFailed))
        assertFalse(message.contains("with that password"))
        assertFalse(message.contains("no master password"))
        assertFalse(message.contains("recovery kit can open"))
        assertFalse(message.contains("still there"))
        assertFalse(message.contains("(") || message.contains(")"))
        assertFalse(message.contains("\u2014") || message.contains("\u2013") || message.contains(" - "))
    }

    @Test
    fun aVaultFileThatCannotBeReadSaysSoAndIsNotAWrongPassword() {
        val message = Copy.errorMessage(VaultErrorKind.VaultUnreadable)
        assertEquals(Copy.VAULT_UNREADABLE, message)
        assertTrue(message.contains("couldn't read the vault file"))
        assertTrue(message.contains("don't clear Sesame's storage"))
        assertFalse(message == Copy.errorMessage(VaultErrorKind.UnlockFailed))
        assertFalse(message == Copy.errorMessage(VaultErrorKind.VaultDamaged))
        assertFalse(message.contains("damaged"))
        assertFalse(message.contains("(") || message.contains(")"))
        assertFalse(message.contains("\u2014") || message.contains("\u2013") || message.contains(" - "))
    }

    @Test
    fun aMissingItemUsesKindNeutralWording() {
        assertEquals("That item is gone.", Copy.errorMessage(VaultErrorKind.ItemNotFound))
    }

    @Test
    fun everyRefusalHasAPlainSentence() {
        val refusals = listOf(
            FillRefusal.NoPasswordField,
            FillRefusal.TooComplex,
            FillRefusal.UnknownWebsite,
            FillRefusal.NotARecognisedBrowser,
            FillRefusal.BrowserSignerNotListed,
            FillRefusal.RequesterChanged,
        ) +
            RefusalReason.entries.map { FillRefusal.UnsafeRequester(it) }
        refusals.forEach { assertTrue(Copy.refusalMessage(it).endsWith(".")) }
    }

    @Test
    fun confirmTitleNamesTheLoginAndTheApp() {
        assertEquals("Fill ada@example.test into Example Login?", Copy.confirmTitle("ada@example.test", "Example Login"))
    }

    @Test
    fun theConfirmationSaysWhatIsSent() {
        assertEquals("Sends the username and password to test.example.app.", Copy.confirmBody("test.example.app", true))
        assertEquals("Sends the username to test.example.app.", Copy.confirmBody("test.example.app", false))
    }

    @Test
    fun aLoginKeptToAnotherAddressIsNamedWithTheWayToAllowIt() {
        val kept = LoginSummary("1", "Example mail", "river.otter", "login.example.test")
        assertEquals(
            "Example mail is saved for another address on this site. " +
                "To fill it here, edit it and set Browser filling to Whole site.",
            Copy.noLoginToFill("mail.example.test", listOf(kept)),
        )
    }

    @Test
    fun everyKindHasALabelAndAFilterLabel() {
        ItemKind.entries.forEach {
            assertTrue(Copy.kindLabel(it).isNotEmpty())
            assertTrue(Copy.kindFilterLabel(it).isNotEmpty())
        }
        assertEquals("All items", Copy.shelfLabel(null, null))
        assertEquals(ItemKind.entries.toSet(), kindFilterOrder.toSet())
        assertEquals(ItemKind.entries.size, kindFilterOrder.size)
    }

    @Test
    fun emptyStateSentencesEndInAFullStopAndHaveNoDashes() {
        listOf(Copy.NO_CODES, Copy.NO_CODE_MATCHES, Copy.NO_RESULTS, Copy.NOTHING_HERE).forEach {
            assertTrue(it.endsWith("."))
            assertFalse(it.contains("\u2014") || it.contains("\u2013"))
        }
    }

    @Test
    fun passwordEncodingIsUtf8() {
        assertArrayEquals("päss€".toByteArray(Charsets.UTF_8), encodePassword("päss€"))
        assertEquals(0, encodePassword("").size)
    }

    @Test
    fun everyFieldKeyHasAPlainLabel() {
        listOf(
            "username", "email", "password", "url", "urls", "recoveryEmail", "recoveryPhone",
            "recoveryNotApplicable", "backupCodes", "fullName", "phone", "addressLine1",
            "addressLine2", "city", "region", "postalCode", "country", "content", "cardholderName",
            "number", "expiry", "securityCode", "brand", "ssid", "securityType", "keyType",
            "publicKey", "privateKey", "passphrase", "productName", "licenseKey", "purchasedFrom",
            "purchaseDate", "documentType", "documentNumber", "issuingAuthority", "issueDate",
            "expiryDate", "attachmentCount", "notes",
        ).forEach {
            val label = Copy.fieldLabel(it)
            assertTrue(it, label.isNotEmpty() && label != it && label[0].isUpperCase())
        }
    }

    @Test
    fun userLabelsWinAndBlankOnesGetAPlainName() {
        assertEquals("Spare code", Copy.customFieldLabel("Spare code", "field:1"))
        assertEquals("Field 2", Copy.customFieldLabel("", "field:1"))
        assertEquals("Old PIN", Copy.legacyFieldLabel("Old PIN"))
        assertEquals("Imported field", Copy.legacyFieldLabel(" "))
    }

    @Test
    fun theCopyNoticeNamesTheFieldAndTheClearTime() {
        assertEquals(
            "Password copied. Clears in 30 seconds.",
            Copy.copied("Password"),
        )
        assertEquals(30_000L, CLIPBOARD_CLEAR_MS)
    }

    @Test
    fun theKitIsSpelledOneCharacterAtATimeInFiveGroups() {
        assertEquals(
            "Group 1: A, B, C, D, E. Group 2: F, G, H, J, K. Group 3: L, M, N, P, Q. " +
                "Group 4: R, S, T, U, V. Group 5: W, X, Y, Z, 2",
            Copy.kitSpelled("ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray()),
        )
    }
}
