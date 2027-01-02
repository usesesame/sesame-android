package app.usesesame.android.ui

import app.usesesame.android.BuildConfig
import app.usesesame.android.pclink.PcLinkBrokenReason
import app.usesesame.android.pclink.PcLinkErrorKind
import app.usesesame.android.pclink.PcLinkException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.util.Locale

class PcLinkCopyTest {
    @Test
    fun anOrdinaryBuildDoesNotOfferPcLink() {
        assertFalse(BuildConfig.pcLinkOffered)
    }

    @Test
    fun everyLinkErrorHasAPlainSentence() {
        PcLinkErrorKind.entries.forEach { kind ->
            val message = PcLinkCopy.errorMessage(PcLinkException(kind))
            assertTrue(kind.name, message.endsWith("."))
            assertFalse(kind.name, message.contains("!"))
            assertFalse(kind.name, message.contains("\u2014") || message.contains("\u2013"))
        }
    }

    @Test
    fun everyBrokenReasonHasAPlainSentence() {
        PcLinkBrokenReason.entries.forEach { reason ->
            val message = PcLinkCopy.broken(reason)
            assertTrue(reason.name, message.endsWith("."))
            assertFalse(reason.name, message.contains("\u2014") || message.contains("\u2013"))
        }
    }

    @Test
    fun fingerprintsAreGroupedForComparisonWithoutChangingTheValue() {
        val fingerprint = "9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32"
        val grouped = PcLinkCopy.groupFingerprint(fingerprint)
        assertEquals(79, grouped.length)
        assertEquals(16, grouped.split(" ").size)
        assertEquals(fingerprint, grouped.replace(" ", ""))
        assertEquals(fingerprint, PcLinkCopy.groupFingerprint(grouped).replace(" ", ""))
    }

    @Test
    fun lastRetrievedIsSeparateFromUpToDate() {
        val never = PcLinkCopy.lastRetrieved(null)
        assertEquals("None yet", never)
        val at = PcLinkCopy.lastRetrieved(1_793_880_000_000L, ZoneOffset.UTC, Locale.US)
        assertTrue(at.isNotEmpty())
        assertFalse(at.contains("Synced", ignoreCase = true))
        assertFalse(at.contains("Up to date", ignoreCase = true))
    }
}
