package app.usesesame.android.biometric

import java.io.File
import java.security.KeyStoreException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OldQuickUnlockTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val old by lazy { folder.newFile("device-unlock.v1") }

    @Test
    fun anUpdateRemovesTheOldFileAndKeyAndKeepsTheNewOne() {
        val current = folder.newFile("biometric-unlock.bin").apply { writeText("current") }
        var keysDeleted = 0
        removeOldQuickUnlock(old) { keysDeleted += 1 }
        assertFalse(old.exists())
        assertEquals(1, keysDeleted)
        assertEquals("current", current.readText())
    }

    @Test
    fun theFileGoesEvenWhenThePhoneRefusesToDeleteTheKey() {
        assertTrue(old.exists())
        removeOldQuickUnlock(old) { throw KeyStoreException() }
        assertFalse(old.exists())
    }

    @Test
    fun aPhoneWithoutTheOldFileIsLeftAlone() {
        removeOldQuickUnlock(File(folder.root, "device-unlock.v1")) { error("the key store was opened") }
    }
}
