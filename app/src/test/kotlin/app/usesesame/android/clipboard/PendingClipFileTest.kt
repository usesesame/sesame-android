package app.usesesame.android.clipboard

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingClipFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file: File by lazy { File(folder.root, "clipboard/pending") }
    private val clip = PendingClip("0f8e2c1a-4b7d-4e9a-9c3e-2a1b5d6f7e80", 40_000L, 12L)

    @Test
    fun aSavedRecordIsReadBackByANewInstance() {
        assertTrue(PendingClipFile(file).save(clip))
        assertEquals(clip, PendingClipFile(file).load())
        assertEquals("${clip.token}\n40000\n12\n", file.readText())
    }

    @Test
    fun theRecordHoldsOnlyTheTokenTheDeadlineAndTheBoot() {
        PendingClipFile(file).save(clip)
        assertEquals(listOf(clip.token, "40000", "12", ""), file.readText().split('\n'))
        assertFalse(File(file.parentFile, "pending.tmp").exists())
    }

    @Test
    fun aBlindClearMarkIsSavedAndReadBack() {
        val marked = clip.copy(blindCleared = true)
        assertTrue(PendingClipFile(file).save(marked))
        assertEquals("${clip.token}\n40000\n12\n1\n", file.readText())
        assertEquals(marked, PendingClipFile(file).load())
    }

    @Test
    fun aRecordWrittenWithoutAMarkReadsAsNotCleared() {
        file.parentFile?.mkdirs()
        file.writeText("${clip.token}\n40000\n12\n")
        assertEquals(clip, PendingClipFile(file).load())
    }

    @Test
    fun aMissingRecordReadsAsNothing() {
        assertNull(PendingClipFile(file).load())
    }

    @Test
    fun removeDeletesTheRecord() {
        val store = PendingClipFile(file)
        store.save(clip)
        store.remove()
        assertNull(store.load())
        assertFalse(file.exists())
    }

    @Test
    fun aDamagedRecordReadsAsNothingAndIsDeleted() {
        val damaged = listOf(
            "",
            "token\n1\n",
            "token\n1\n2",
            "token\n1\n2\nextra\n",
            "token\n1\n2\n0\n",
            "token\n1\n2\n2\n",
            "token\n1\n2\n1",
            "token\n1\n2\n1\nextra\n",
            "tok en\n1\n2\n",
            "token\nsoon\n2\n",
            "token\n1\nlater\n",
            "${"a".repeat(65)}\n1\n2\n",
            "token\n99999999999999999999\n2\n",
        )
        for (text in damaged) {
            file.parentFile?.mkdirs()
            file.writeText(text)
            assertNull(text, PendingClipFile(file).load())
            assertFalse(text, file.exists())
        }
    }

    @Test
    fun anOversizedRecordReadsAsNothing() {
        file.parentFile?.mkdirs()
        file.writeText("token\n1\n2\n" + " ".repeat(300))
        assertNull(PendingClipFile(file).load())
        assertFalse(file.exists())
    }

    @Test
    fun aTokenThatCouldBreakTheFormatIsNotSaved() {
        val store = PendingClipFile(file)
        assertFalse(store.save(clip.copy(token = "bad\ntoken")))
        assertFalse(store.save(clip.copy(token = "")))
        assertFalse(file.exists())
    }

    @Test
    fun saveReportsFailureWhenTheFolderCannotBeCreated() {
        val blocker = File(folder.root, "blocked")
        blocker.writeText("not a folder")
        assertFalse(PendingClipFile(File(blocker, "pending")).save(clip))
    }
}
