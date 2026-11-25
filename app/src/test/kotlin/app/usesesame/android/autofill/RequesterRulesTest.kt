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
}
