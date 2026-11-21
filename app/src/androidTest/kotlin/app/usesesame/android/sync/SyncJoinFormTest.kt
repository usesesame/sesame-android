package app.usesesame.android.sync

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.ui.SyncCopy
import app.usesesame.android.ui.SyncJoinProbeActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val UI_TIMEOUT_MS = 15_000L
private const val FICTIONAL_PAIRING_CODE = "ABCDEFGHJK"
private const val FICTIONAL_MASTER_PASSWORD = "fictional-otter-meadow-42"

@RunWith(AndroidJUnit4::class)
class SyncJoinFormTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test
    fun joinSyncFollowsFieldsThatWereFilledWithoutTyping() {
        ActivityScenario.launch(SyncJoinProbeActivity::class.java).use { scenario ->
            assertFalse("Join Sync is enabled before anything was entered.", joinButton().isEnabled)
            assertNotNull(
                "The join form does not say the phone's items will be replaced.",
                device.findObject(By.textStartsWith(SyncCopy.joinWarning(3)!!.substringBefore(" Sesame"))),
            )

            field(SyncCopy.PAIRING_CODE).setText(FICTIONAL_PAIRING_CODE)
            device.waitForIdle()
            assertFalse("Join Sync is enabled with only the pairing code.", joinButton().isEnabled)

            field(SyncCopy.MASTER_PASSWORD).setText(FICTIONAL_MASTER_PASSWORD)
            assertTrue(
                "Join Sync stayed disabled after both fields were set.",
                joinButton().wait(Until.enabled(true), UI_TIMEOUT_MS),
            )
            joinButton().click()
            device.waitForIdle()
            scenario.onActivity { assertEquals(1, it.joinRequests.get()) }

            field(SyncCopy.MASTER_PASSWORD).setText("")
            assertTrue(
                "Join Sync stayed enabled after the master password was cleared.",
                joinButton().wait(Until.enabled(false), UI_TIMEOUT_MS),
            )
        }
    }

    private fun joinButton(): UiObject2 {
        val label = device.wait(Until.findObject(By.text(SyncCopy.JOIN)), UI_TIMEOUT_MS)
        assertNotNull("The Join Sync button is not on screen.", label)
        return if (label.isClickable) label else label.parent ?: label
    }

    private fun field(label: String): UiObject2 {
        val field = device.wait(
            Until.findObject(By.clazz("android.widget.EditText").desc(label)),
            UI_TIMEOUT_MS,
        )
        assertNotNull("The $label field is not on screen.", field)
        return field
    }
}
