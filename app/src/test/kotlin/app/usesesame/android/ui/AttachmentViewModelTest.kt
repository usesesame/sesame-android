package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AttachmentViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1000L }, NoIdleScheduler())
    private lateinit var model: AttachmentViewModel
    private val attachment = DocumentAttachment("fictional-id", "example.txt", "text/plain", 3uL)

    @Before fun setup() {
        sessions.unlock("/fictional", engine.correctPassword.copyOf())
        model = AttachmentViewModel(sessions, scheduler, "document", 1u)
    }

    @Test fun concurrentGrantAndLockFinishAndWipeThePassword() {
        scheduler.deferMain = true
        model.requestExport(attachment)
        val password = engine.correctPassword.copyOf()
        val start = CountDownLatch(1)
        val finished = CountDownLatch(2)
        val grant = thread(isDaemon = true) {
            try { start.await(); model.grant(password) } finally { finished.countDown() }
        }
        val lock = thread(isDaemon = true) {
            try { start.await(); sessions.lock() } finally { finished.countDown() }
        }
        start.countDown()
        assertTrue(finished.await(5, TimeUnit.SECONDS))
        grant.join(1_000)
        lock.join(1_000)
        scheduler.settle()
        assertTrue(password.all { it == 0.toByte() })
        assertTrue(engine.sessions.single().locked)
    }

    @Test fun importedBytesAreWipedWhenAStaleRevisionIsRefused() {
        val bytes = byteArrayOf(1, 2, 3)
        engine.sessions.single().attachmentFailure = VaultErrorKind.RevisionConflict
        model.add("example.txt", "text/plain") { bytes }
        scheduler.settle()
        assertTrue(bytes.all { it == 0.toByte() })
        assertEquals(VaultErrorKind.RevisionConflict, model.problem?.kind)
    }

    @Test fun lockingBeforeReadFinishesWipesBytesAndDoesNotWrite() {
        val bytes = byteArrayOf(1, 2, 3)
        model.add("example.txt", "text/plain") { sessions.lock(); bytes }
        scheduler.settle()
        assertTrue(bytes.all { it == 0.toByte() })
        assertTrue(engine.sessions.single().attachmentInputs.isEmpty())
    }

    @Test fun wrongPasswordAndCancelledPickerDoNotReadContent() {
        model.requestExport(attachment)
        val wrong = "fictional-wrong".toByteArray()
        model.grant(wrong)
        scheduler.settle()
        assertTrue(wrong.all { it == 0.toByte() })
        assertEquals(VaultErrorKind.PasswordIncorrect, model.problem?.kind)
        model.cancelPrompt()
        model.requestExport(attachment)
        model.grant(engine.correctPassword.copyOf())
        scheduler.settle()
        model.cancelExport()
        assertNull(model.export)
        assertTrue(engine.sessions.single().attachmentOutputs.isEmpty())
    }

    @Test fun failedExportWipesTheReturnedBytes() {
        model.requestExport(attachment)
        model.grant(engine.correctPassword.copyOf())
        scheduler.settle()
        model.save { object : OutputStream() { override fun write(b: Int) { throw IOException() } } }
        scheduler.settle()
        assertEquals(VaultErrorKind.StorageFailed, model.problem?.kind)
        assertEquals(AttachmentCopy.IO_FAILED, AttachmentCopy.message(model.problem!!))
        assertTrue(engine.sessions.single().attachmentOutputs.single().all { it == 0.toByte() })
    }

    @Test fun anOversizedAttachmentDoesNotReportTheVaultImportLimit() {
        model.add("example.txt", "text/plain") { throw VaultException(VaultErrorKind.TooLarge) }
        scheduler.settle()
        assertEquals(VaultErrorKind.TooLarge, model.problem?.kind)
        assertEquals(AttachmentCopy.TOO_LARGE, AttachmentCopy.message(model.problem!!))
        assertFalse(AttachmentCopy.message(model.problem!!).contains("64 MiB"))
    }

    @Test fun anInputReadFailureUsesTheAttachmentMessage() {
        model.add("example.txt", "text/plain") { throw IOException() }
        scheduler.settle()
        assertEquals(VaultErrorKind.StorageFailed, model.problem?.kind)
        assertEquals(AttachmentCopy.IO_FAILED, AttachmentCopy.message(model.problem!!))
    }

    @Test fun aValidationFailureKeepsItsAttachmentContext() {
        model.add("example.txt", "text/plain") {
            throw VaultException(VaultErrorKind.Validation, reason = ValidationReason.TooMany, fieldKey = "attachments")
        }
        scheduler.settle()
        assertEquals("attachments", model.problem?.fieldKey)
        assertEquals(AttachmentCopy.TOO_MANY, AttachmentCopy.message(model.problem!!))
    }

    @Test fun releaseWipesAQueuedPassword() {
        model.requestExport(attachment)
        val password = engine.correctPassword.copyOf()
        model.grant(password)
        model.release()
        assertTrue(password.all { it == 0.toByte() })
    }
    @Test fun lockingDuringExportStopsLaterChunksAndWipesBytes() {
        engine.sessions.single().attachmentRead = ByteArray(128 * 1024) { 7 }
        model.requestExport(attachment)
        model.grant(engine.correctPassword.copyOf())
        scheduler.settle()
        var written = 0
        model.save {
            object : OutputStream() {
                override fun write(b: Int) { written++ }
                override fun write(b: ByteArray, off: Int, len: Int) {
                    written += len
                    sessions.lock()
                }
            }
        }
        scheduler.settle()
        assertEquals(64 * 1024, written)
        assertTrue(engine.sessions.single().attachmentOutputs.single().all { it == 0.toByte() })
    }

    @Test fun aQueuedRemovalCannotRunInANewSession() {
        model.remove(attachment)
        sessions.lock()
        sessions.unlock("/fictional", engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(0, engine.sessions.last().attachmentRemoveCalls)
    }

    @Test fun lockWipesQueuedPasswordBeforeMainThreadRuns() {
        scheduler.deferMain = true
        model.requestExport(attachment)
        val password = engine.correctPassword.copyOf()
        model.grant(password)
        sessions.lock()
        assertTrue(password.all { it == 0.toByte() })
        scheduler.settle()
    }

    @Test fun queuedListResultCannotPublishAfterLockAndUnlock() {
        scheduler.deferMain = true
        engine.sessions.single().attachmentList = listOf(attachment)
        model.load()
        scheduler.runBackground()
        sessions.lock()
        sessions.unlock("/fictional", engine.correctPassword.copyOf())
        scheduler.runMain()
        assertTrue(model.attachments.isEmpty())
    }

    @Test fun queuedPresenceResultCannotPublishAfterLockAndUnlock() {
        scheduler.deferMain = true
        model.requestExport(attachment)
        model.grant(engine.correctPassword.copyOf())
        scheduler.runBackground()
        sessions.lock()
        sessions.unlock("/fictional", engine.correctPassword.copyOf())
        scheduler.runMain()
        assertNull(model.export)
    }

    @Test fun oldPromptCannotGrantPresenceInNewSession() {
        scheduler.deferMain = true
        model.requestExport(attachment)
        sessions.lock()
        sessions.unlock("/fictional", engine.correctPassword.copyOf())
        val password = engine.correctPassword.copyOf()
        model.grant(password)
        assertTrue(password.all { it == 0.toByte() })
        scheduler.settle()
        assertNull(model.export)
    }

}
