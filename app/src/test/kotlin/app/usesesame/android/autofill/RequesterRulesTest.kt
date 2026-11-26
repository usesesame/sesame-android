package app.usesesame.android.autofill

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequesterRulesTest {
    private val own = "app.usesesame.android"

    @Test
    fun hexIsLowercaseAndZeroPadded() {
        assertEquals("000fa0ff", RequesterRules.toLowerHex(byteArrayOf(0, 15, -96, -1)))
    }

    @Test
    fun sha256MatchesTheKnownDigestOfAbc() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            RequesterRules.sha256Hex("abc".toByteArray()),
        )
    }

    @Test
    fun ownPackageIsRefused() {
        assertEquals(RefusalReason.OwnPackage, RequesterRules.refusalFor(own, own))
    }

    @Test
    fun missingOrMalformedPackagesAreRefused() {
        assertEquals(RefusalReason.NoPackage, RequesterRules.refusalFor(null, own))
        assertEquals(RefusalReason.NoPackage, RequesterRules.refusalFor("", own))
        assertEquals(RefusalReason.NoPackage, RequesterRules.refusalFor("nodots", own))
        assertEquals(RefusalReason.NoPackage, RequesterRules.refusalFor("a.b c", own))
        assertEquals(RefusalReason.NoPackage, RequesterRules.refusalFor("a." + "b".repeat(300), own))
    }

    @Test
    fun ordinaryPackageIsAllowed() {
        assertNull(RequesterRules.refusalFor("app.usesesame.android.filltarget", own))
        assertNull(RequesterRules.refusalFor("com.example.mail_app", own))
    }

    @Test
    fun singleSignerUsesTheLastCertificateOfTheHistory() {
        val old = byteArrayOf(1)
        val current = byteArrayOf(2)
        val digests = RequesterRules.currentSignerDigests(false, listOf(current), listOf(old, current))
        assertEquals(listOf(RequesterRules.sha256Hex(current)), digests)
    }

    @Test
    fun rotatedPastCertificateIsNotPartOfTheTarget() {
        val old = byteArrayOf(1)
        val current = byteArrayOf(2)
        val digests = RequesterRules.currentSignerDigests(false, null, listOf(old, current))!!
        assertEquals(1, digests.size)
        assertEquals(RequesterRules.sha256Hex(current), digests.single())
    }

    @Test
    fun multipleSignersUseEveryContentsSignerSortedAndDistinct() {
        val a = byteArrayOf(1)
        val b = byteArrayOf(2)
        val digests = RequesterRules.currentSignerDigests(true, listOf(b, a, b), null)!!
        assertEquals(listOf(RequesterRules.sha256Hex(a), RequesterRules.sha256Hex(b)).sorted(), digests)
    }

    @Test
    fun missingCertificatesGiveNoDigests() {
        assertNull(RequesterRules.currentSignerDigests(false, null, null))
        assertNull(RequesterRules.currentSignerDigests(false, null, emptyList()))
        assertNull(RequesterRules.currentSignerDigests(true, emptyList(), null))
        assertNull(RequesterRules.currentSignerDigests(true, null, listOf(byteArrayOf(1))))
    }

    @Test
    fun labelsDropControlCharactersAndAreShortened() {
        assertEquals("ExampleLogin", RequesterRules.displayLabel("Example\u0007Login", "a.b"))
        assertEquals("a.b", RequesterRules.displayLabel("\u0000\n", "a.b"))
        assertEquals(64, RequesterRules.displayLabel("x".repeat(200), "a.b").length)
    }

    @Test
    fun labelsDropDirectionControlsAndLineSeparators() {
        val controls = "\u061c\u200e\u200f\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069\u2028\u2029\u0085"
        assertEquals("BankSesame", RequesterRules.displayLabel("Bank${controls}Sesame", "a.b"))
        assertEquals("Bank Sesame", RequesterRules.displayLabel("Bank\u202e\u2066 Sesame", "a.b"))
        assertEquals("a.b", RequesterRules.displayLabel(controls, "a.b"))
        assertEquals("Exämple 日本語", RequesterRules.displayLabel("Exämple 日本語", "a.b"))
    }

    @Test
    fun labelsDropInvisibleAndFormatCharacters() {
        val invisible = "\u200b\u2060\ufeff\u00ad\u180e\u200c\u200d\u2061\u2064"
        assertEquals("Northwind", RequesterRules.displayLabel("North${invisible}wind", "test.example.app"))
        assertEquals("test.example.app", RequesterRules.displayLabel(invisible, "test.example.app"))
        assertEquals("Northwind", RequesterRules.displayLabel("North\udb40\udc01wind", "test.example.app"))
        assertEquals("Exämple 日本語", RequesterRules.displayText("Exämple 日本語"))
    }

    @Test
    fun labelsKeepJoinersBetweenVisibleCharacters() {
        val persian = "می\u200cخواهم"
        assertEquals(persian, RequesterRules.displayLabel(persian, "test.example.app"))
        val family = "\ud83d\udc69\u200d\ud83d\udc69\u200d\ud83d\udc67"
        assertEquals(family, RequesterRules.displayLabel(family, "test.example.app"))
        val indic = "क\u094d\u200dष"
        assertEquals(indic, RequesterRules.displayLabel(indic, "test.example.app"))
    }

    @Test
    fun labelsDropJoinersThatAreNotBetweenVisibleCharacters() {
        val packageName = "test.example.app"
        assertEquals("Bank", RequesterRules.displayLabel("\u200cBank", packageName))
        assertEquals("Bank", RequesterRules.displayLabel("Bank\u200d", packageName))
        assertEquals("Bank  Sesame", RequesterRules.displayLabel("Bank \u200c Sesame", packageName))
        assertEquals("BankSesame", RequesterRules.displayLabel("Bank\u200b\u200cSesame", packageName))
        assertEquals("BankSesame", RequesterRules.displayLabel("Bank\u200c\u200dSesame", packageName))
        assertEquals("BankSesame", RequesterRules.displayLabel("Bank\u200e\u200cSesame", packageName))
        assertEquals(packageName, RequesterRules.displayLabel("\u200c\u200d", packageName))
    }

    @Test
    fun labelsOfBlankLookingLettersFallBackToThePackageName() {
        val packageName = "test.example.app"
        listOf(0x3164, 0x115f, 0x1160, 0xffa0, 0x2800, 0x034f, 0x17b4, 0x17b5).forEach { codePoint ->
            val letter = String(Character.toChars(codePoint))
            assertEquals(packageName, RequesterRules.displayLabel(letter, packageName))
            assertEquals(packageName, RequesterRules.displayLabel(" $letter$letter ", packageName))
        }
        assertEquals(packageName, RequesterRules.displayLabel("\u3164\u2800\u115f\u1160\uffa0\u034f  ", packageName))
        assertEquals(packageName, RequesterRules.displayLabel("\u3164\u200c\u2800", packageName))
    }

    @Test
    fun labelsWithAVisibleCharacterKeepBlankLookingLetters() {
        assertEquals("Bank\u3164Sesame", RequesterRules.displayLabel("Bank\u3164Sesame", "test.example.app"))
        assertEquals("\u3164B", RequesterRules.displayLabel("\u3164B", "test.example.app"))
    }
}
