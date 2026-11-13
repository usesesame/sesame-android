package app.usesesame.android.ui

import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentCopyTest {
    @Test
    fun oversizedAndStorageFailuresUseAttachmentWording() {
        val tooLarge = AttachmentProblem(VaultErrorKind.TooLarge)
        val storage = AttachmentProblem(VaultErrorKind.StorageFailed)
        assertEquals(AttachmentCopy.TOO_LARGE, AttachmentCopy.message(tooLarge))
        assertEquals(AttachmentCopy.IO_FAILED, AttachmentCopy.message(storage))
        assertNotEquals(Copy.errorMessage(VaultErrorKind.TooLarge), AttachmentCopy.message(tooLarge))
        assertNotEquals(Copy.errorMessage(VaultErrorKind.StorageFailed), AttachmentCopy.message(storage))
        assertFalse(AttachmentCopy.message(tooLarge).contains("64 MiB"))
        assertFalse(AttachmentCopy.message(tooLarge).contains("import"))
    }

    @Test
    fun validationFailuresKeepTheirFieldAndReason() {
        fun message(key: String, reason: ValidationReason) =
            AttachmentCopy.message(AttachmentProblem(VaultErrorKind.Validation, reason, key))

        assertEquals(AttachmentCopy.EMPTY, message("attachment", ValidationReason.Required))
        assertEquals(AttachmentCopy.TOO_LARGE, message("attachment", ValidationReason.TooLong))
        assertEquals(AttachmentCopy.REFUSED, message("attachment", ValidationReason.Invalid))
        assertEquals(AttachmentCopy.TOO_MANY, message("attachments", ValidationReason.TooMany))
        assertEquals(AttachmentCopy.NAME_MISSING, message("filename", ValidationReason.Required))
        assertEquals(AttachmentCopy.NAME_TOO_LONG, message("filename", ValidationReason.TooLong))
        assertEquals(AttachmentCopy.NAME_INVALID, message("filename", ValidationReason.Invalid))
        assertEquals(AttachmentCopy.TYPE_INVALID, message("contentType", ValidationReason.Invalid))
        assertEquals(AttachmentCopy.REFUSED, message("unknown", ValidationReason.Invalid))
        val vaultFull = message("vault", ValidationReason.VaultFull)
        assertTrue(vaultFull.contains("vault is full"))
        assertNotEquals(AttachmentCopy.REFUSED, vaultFull)
    }

    @Test
    fun sizesAreShownInKilobytesOrMegabytes() {
        assertEquals("1 KB", AttachmentCopy.sizeLabel(1024UL))
        assertEquals("5 KB", AttachmentCopy.sizeLabel(5UL * 1024UL))
        assertEquals("1.5 MB", AttachmentCopy.sizeLabel(1536UL * 1024UL))
        assertEquals("5 MB", AttachmentCopy.sizeLabel(5UL * 1024UL * 1024UL))
        assertFalse(AttachmentCopy.sizeLabel(2048UL).contains("bytes"))
    }

    @Test
    fun otherKindsUseTheSharedMessages() {
        listOf(VaultErrorKind.RevisionConflict, VaultErrorKind.PasswordIncorrect, VaultErrorKind.Internal).forEach {
            assertEquals(Copy.errorMessage(it), AttachmentCopy.message(AttachmentProblem(it)))
        }
    }

    @Test
    fun aProblemKeepsTheTypedFailureAndUsesTheCallerFallback() {
        val validation = attachmentProblem(
            VaultException(VaultErrorKind.Validation, reason = ValidationReason.TooLong, fieldKey = "filename"),
        )
        assertEquals(VaultErrorKind.Validation, validation.kind)
        assertEquals(ValidationReason.TooLong, validation.reason)
        assertEquals("filename", validation.fieldKey)
        assertEquals(VaultErrorKind.StorageFailed, attachmentProblem(IOException(), VaultErrorKind.StorageFailed).kind)
    }

    @Test
    fun everyAttachmentMessageIsAPlainSentence() {
        listOf(
            AttachmentCopy.TOO_LARGE, AttachmentCopy.IO_FAILED, AttachmentCopy.EMPTY, AttachmentCopy.TOO_MANY,
            AttachmentCopy.NAME_MISSING, AttachmentCopy.NAME_TOO_LONG, AttachmentCopy.NAME_INVALID,
            AttachmentCopy.TYPE_INVALID, AttachmentCopy.REFUSED,
        ).forEach {
            assertTrue(it.endsWith("."))
            assertFalse(it.contains("!") || it.contains("\u2014") || it.contains("\u2013"))
        }
    }
}
