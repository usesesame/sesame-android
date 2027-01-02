package app.usesesame.android.journey

import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.sesame
import app.usesesame.android.ui.ImportCopy
import app.usesesame.android.ui.ImportProbeActivity
import app.usesesame.android.ui.PickedExport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val UI_TIMEOUT_MS = 15_000L
private const val DATABASE_PASSWORD = "fictional-harbor-lamp"

@RunWith(AndroidJUnit4::class)
class ImportLeavingTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val fixture = VaultFixture(instrumentation)

    @Before
    fun setUp() {
        fixture.replaceWithFictionalVault()
        val app = instrumentation.targetContext.sesame
        app.sessions.unlock(app.repository.vaultPath, MASTER_PASSWORD.toByteArray())
    }

    @After
    fun tearDown() = fixture.restore()

    @Test
    fun leavingSesameDropsTheDatabaseAndItsPassword() {
        ActivityScenario.launch(ImportProbeActivity::class.java).use { scenario ->
            scenario.chooseDatabase()
            typePassword()

            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertTrue(
                "Sesame does not say that nothing was added.",
                device.wait(Until.hasObject(By.text(ImportCopy.LEFT)), UI_TIMEOUT_MS),
            )

            scenario.chooseDatabase()
            assertTrue("The password came back.", passwordField().text.isNullOrEmpty())
        }
    }

    @Test
    fun turningThePhoneKeepsTheDatabaseButNotItsPassword() {
        ActivityScenario.launch(ImportProbeActivity::class.java).use { scenario ->
            scenario.chooseDatabase()
            typePassword()

            scenario.recreate()
            assertTrue("The password came back.", passwordField().text.isNullOrEmpty())
        }
    }

    private fun ActivityScenario<ImportProbeActivity>.chooseDatabase() {
        assertTrue("The formats did not load.", device.wait({ formatsLoaded() }, UI_TIMEOUT_MS))
        onActivity {
            it.model.selectFormat(ImportCopy.KEEPASS_DATABASE_ID)
            it.model.chooseFile(PickedExport(name = { "home.kdbx" }, read = { _ -> ByteArray(0) }))
        }
    }

    private fun ActivityScenario<ImportProbeActivity>.formatsLoaded(): Boolean {
        var loaded = false
        onActivity { loaded = it.model.formats.isNotEmpty() }
        return loaded
    }

    private fun typePassword() {
        passwordField().setText(DATABASE_PASSWORD)
        assertEquals(DATABASE_PASSWORD.length, passwordField().text.length)
    }

    private fun passwordField(): UiObject2 {
        val field = device.wait(
            Until.findObject(By.clazz("android.widget.EditText").desc(ImportCopy.DATABASE_PASSWORD)),
            UI_TIMEOUT_MS,
        )
        assertNotNull("The database password field is not on screen.", field)
        return field
    }
}
