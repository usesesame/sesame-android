package app.usesesame.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class PasskeyCopyTest {
    private val day = formatDay(1_780_000_000UL, ZoneId.of("UTC"), Locale.UK)

    @Test
    fun aPasskeyForTheLoginsOwnSiteShowsOnlyItsDay() {
        assertEquals("Created 28 May 2026", Copy.passkeyAbout(null, day))
    }

    @Test
    fun aPasskeyForAnotherSiteNamesIt() {
        assertEquals("id.example.test, created 28 May 2026", Copy.passkeyAbout("id.example.test", day))
    }
}
