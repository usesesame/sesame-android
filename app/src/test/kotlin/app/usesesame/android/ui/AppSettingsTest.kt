package app.usesesame.android.ui

import app.usesesame.android.settings.AppSettings
import app.usesesame.android.settings.AutoLockChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    @Test
    fun invalidStoredValuesUseTheDefault() {
        for (value in listOf<Long?>(null, 0, -1, Long.MAX_VALUE, 123)) {
            assertEquals(AutoLockChoice.FiveMinutes, AppSettings({ value }, { true }).choice)
        }
        assertEquals(AutoLockChoice.OneMinute, AppSettings({ 60_000 }, { true }).choice)
    }

    @Test
    fun anInterruptedWriteDoesNotChangeTheSelectedTimeout() {
        val settings = AppSettings({ null }, { false })
        assertFalse(settings.select(AutoLockChoice.OneMinute))
        assertEquals(AutoLockChoice.FiveMinutes, settings.choice)
    }

    @Test
    fun aSavedChoiceIsReadAfterRestart() {
        var stored: Long? = null
        val settings = AppSettings({ stored }, { stored = it; true })
        assertTrue(settings.select(AutoLockChoice.FifteenMinutes))
        assertEquals(AutoLockChoice.FifteenMinutes, AppSettings({ stored }, { true }).choice)
    }
}
