package app.usesesame.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class KitFileTest {
    @Test
    fun theFileHoldsTheDesktopRecoveryKitText() {
        val text = String(KitFile.bytes("ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray()), Charsets.UTF_8)
        assertEquals(
            "Sesame recovery kit\n\nABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2\n\nKeep this file somewhere Sesame " +
                "cannot reach: a password manager entry elsewhere, printed and stored safely, or an " +
                "encrypted drive Sesame does not have access to. Anyone who has this kit and your " +
                "device can open your vault.\n",
            text,
        )
    }

    @Test
    fun theFileIsATextFileWithAFixedName() {
        assertEquals("sesame-recovery-kit.txt", KitFile.NAME)
        assertEquals("text/plain", KitFile.MIME_TYPE)
    }
}
