package app.usesesame.android.ui

import app.usesesame.android.settings.ThemeChoice
import app.usesesame.android.settings.ThemeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeSettingsTest {
    @Test
    fun missingOrUnknownValuesFollowTheSystem() {
        for (value in listOf(null, "", "sepia", "DARK")) {
            assertEquals(ThemeChoice.System, ThemeSettings({ value }, { true }).choice)
        }
        assertEquals(ThemeChoice.Dark, ThemeSettings({ "dark" }, { true }).choice)
    }

    @Test
    fun aFailedWriteKeepsTheCurrentTheme() {
        val settings = ThemeSettings({ "light" }, { false })
        assertFalse(settings.select(ThemeChoice.Dark))
        assertEquals(ThemeChoice.Light, settings.choice)
    }

    @Test
    fun aSavedThemeIsReadAfterRestart() {
        var stored: String? = null
        val settings = ThemeSettings({ stored }, { stored = it; true })
        assertTrue(settings.select(ThemeChoice.Dark))
        assertEquals(ThemeChoice.Dark, ThemeSettings({ stored }, { true }).choice)
    }

    @Test
    fun onlyTheSystemChoiceFollowsTheSystem() {
        assertTrue(ThemeChoice.System.isDark(systemDark = true))
        assertFalse(ThemeChoice.System.isDark(systemDark = false))
        assertFalse(ThemeChoice.Light.isDark(systemDark = true))
        assertTrue(ThemeChoice.Dark.isDark(systemDark = false))
    }
}
