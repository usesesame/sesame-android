package app.usesesame.android.ui

import app.usesesame.android.theme.AvatarTones
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemAvatarTest {
    @Test
    fun itemsHaveTheSameColourAsOnTheDesktop() {
        val desktop = mapOf(
            "Figma" to Color(0xFF99404B),
            "Google" to Color(0xFFA34E2C),
            "GitHub" to Color(0xFF26614A),
            "Harbor Bank" to Color(0xFF74466F),
            "Linden Library" to Color(0xFF8A6212),
            "Slack" to Color(0xFF82365A),
        )
        assertEquals(desktop, desktop.mapValues { (title, _) -> AvatarTones[avatarTone(title)] })
    }

    @Test
    fun aTitleOfAnyScriptOrNoneHasAColour() {
        listOf("", " ", "Ąžuolas", "銀行", "🦦 otter").forEach { title -> AvatarTones[avatarTone(title)] }
    }

    @Test
    fun initialsComeFromTheFirstTwoWords() {
        assertEquals("HB", initials("Harbor Bank"))
        assertEquals("G", initials("github"))
        assertEquals("EM", initials("  example  mail account"))
        assertEquals("🦦O", initials("🦦 otter"))
        assertEquals("", initials("  "))
    }
}
