package app.usesesame.android.journey

import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.R
import app.usesesame.android.autofill.SesameAutofillService
import app.usesesame.android.sesame
import app.usesesame.android.ui.Copy
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val MASTER_PASSWORD = "fictional-otter-meadow-42"
private const val FIXTURE_ASSET = "fictional-3.sesame"
private const val TARGET_PACKAGE = "app.usesesame.android.filltarget"
private const val TARGET_LABEL = "Example Login"
private const val FIRST_USERNAME = "river.otter@example.test"
private const val FIRST_PASSWORD = "Fictional-Pass-0001"
private const val USERNAME_HINT = "Username"
private const val PASSWORD_HINT = "Password"
private const val AUTOFILL_SETTING = "autofill_service"
private const val SERVICE_PATTERN = "[A-Za-z0-9_./-]+"
private const val BACKUP_FOLDER = "journey-vault-backup"
private const val HAD_VAULT_MARKER = "had-vault"
private const val UI_TIMEOUT_MS = 5_000L
private const val UNLOCK_TIMEOUT_MS = 15_000L
private const val POLL_TIMEOUT_MS = 500L

@RunWith(AndroidJUnit4::class)
class ProviderJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation: UiAutomation = instrumentation.uiAutomation
    private val device: UiDevice = UiDevice.getInstance(instrumentation)
    private val context: Context = instrumentation.targetContext
    private val app = context.sesame
    private val vaultDirectory = File(app.repository.vaultPath).parentFile!!
    private val backupDirectory = File(context.cacheDir, BACKUP_FOLDER)
    private val serviceName = ComponentName(context, SesameAutofillService::class.java).flattenToShortString()
    private val unlockSuggestion = context.getString(R.string.autofill_unlock)
    private var savedService: String? = null

    @Before
    fun setUp() {
        restoreVault()
        val current = readService()
        assertTrue(
            "The current autofill service value is not one this test can restore safely.",
            current == "null" || current.isEmpty() || Regex(SERVICE_PATTERN).matches(current),
        )
        savedService = current
        val installed = shell("pm path $TARGET_PACKAGE")
        assertTrue(
            "Example Login ($TARGET_PACKAGE) is not installed. Install the filltarget debug APK first.",
            installed.contains("package:"),
        )
        backUpVault()
        app.sessions.lock()
        vaultDirectory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        installFictionalVault()
        app.sessions.lock()
        shell("settings put secure $AUTOFILL_SETTING $serviceName")
        assertEquals(serviceName, readService())
        shell("am force-stop $TARGET_PACKAGE")
    }

    @After
    fun tearDown() {
        try {
            shell("am force-stop $TARGET_PACKAGE")
            app.sessions.lock()
            restoreVault()
        } finally {
            restoreService()
        }
    }

    @Test
    fun fillAndSignIn() {
        launchTarget()
        requestUnlockSuggestion()
        awaitText(Copy.fillTitle(TARGET_LABEL), UI_TIMEOUT_MS, "Sesame's unlock screen")
        unlockWithMasterPassword()
        awaitFirstLoginAndPick()
        awaitText(Copy.confirmTitle(FIRST_USERNAME, TARGET_LABEL), UI_TIMEOUT_MS, "the fill confirmation")
        clickText(Copy.FILL)

        assertTrue(
            "Example Login did not receive the username.",
            device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "username").text(FIRST_USERNAME)), UI_TIMEOUT_MS),
        )
        val password = textOf("password")
        assertTrue("Example Login did not receive a password.", password.isNotEmpty() && password != PASSWORD_HINT)
        assertEquals("The password field has the wrong length.", FIRST_PASSWORD.length, password.length)

        device.wait(Until.findObject(By.res(TARGET_PACKAGE, "sign_in")), UI_TIMEOUT_MS)?.click()
            ?: throw AssertionError("Example Login has no sign in button on screen.")
        assertTrue(
            "Example Login did not show the signed in message.",
            device.wait(
                Until.hasObject(By.res(TARGET_PACKAGE, "status").text("Signed in as $FIRST_USERNAME")),
                UI_TIMEOUT_MS,
            ),
        )
    }

    @Test
    fun backingOutLeavesBothFieldsEmpty() {
        launchTarget()
        requestUnlockSuggestion()
        awaitText(Copy.fillTitle(TARGET_LABEL), UI_TIMEOUT_MS, "Sesame's unlock screen")
        backOutOfSesame()
        assertFieldsEmpty()
        assertFalse("The vault must still be locked.", app.sessions.isUnlocked())

        requestUnlockSuggestion()
        awaitText(Copy.fillTitle(TARGET_LABEL), UI_TIMEOUT_MS, "Sesame's unlock screen")
        unlockWithMasterPassword()
        awaitText(FIRST_USERNAME, UNLOCK_TIMEOUT_MS, "the login list", exactMatch = false)
        backOutOfSesame()
        assertFieldsEmpty()
    }

    private fun launchTarget() {
        device.wakeUp()
        val intent = context.packageManager.getLaunchIntentForPackage(TARGET_PACKAGE)
            ?: throw AssertionError("Example Login ($TARGET_PACKAGE) has no launch intent.")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
        assertTrue(
            "Example Login did not come to the front.",
            device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "username")), UI_TIMEOUT_MS),
        )
    }

    private fun requestUnlockSuggestion() {
        val fields = listOf("username", "password", "username")
        for (field in fields) {
            device.wait(Until.findObject(By.res(TARGET_PACKAGE, field)), UI_TIMEOUT_MS)?.click()
                ?: throw AssertionError("Example Login has no $field field on screen.")
            val deadline = SystemClock.uptimeMillis() + UI_TIMEOUT_MS
            while (SystemClock.uptimeMillis() < deadline) {
                val suggestion = findUnlockSuggestion()
                if (suggestion != null) {
                    suggestion.click()
                    return
                }
            }
        }
        throw AssertionError("The \"$unlockSuggestion\" suggestion showed neither as a dropdown item nor in the keyboard strip.")
    }

    private fun findUnlockSuggestion(): UiObject2? =
        device.wait(Until.findObject(By.text(unlockSuggestion)), POLL_TIMEOUT_MS)
            ?: device.wait(Until.findObject(By.desc(unlockSuggestion)), POLL_TIMEOUT_MS)

    private fun unlockWithMasterPassword() {
        device.wait(Until.findObject(By.desc(Copy.MASTER_PASSWORD)), UI_TIMEOUT_MS)?.click()
            ?: throw AssertionError("Sesame's unlock screen has no master password field.")
        shell("input text $MASTER_PASSWORD")
        clickText(Copy.UNLOCK)
    }

    private fun awaitFirstLoginAndPick() {
        val row = device.wait(Until.findObject(By.textContains(FIRST_USERNAME)), UNLOCK_TIMEOUT_MS)
            ?: throw AssertionError("The login list did not show $FIRST_USERNAME after unlocking.")
        row.click()
    }

    private fun backOutOfSesame() {
        val title = Copy.fillTitle(TARGET_LABEL)
        repeat(3) {
            if (!device.hasObject(By.text(title))) return@repeat
            device.pressBack()
            device.wait(Until.gone(By.text(title)), UI_TIMEOUT_MS / 2)
        }
        assertFalse("Sesame is still on screen after pressing back.", device.hasObject(By.text(title)))
        assertTrue(
            "Example Login did not come back after backing out of Sesame.",
            device.wait(Until.hasObject(By.res(TARGET_PACKAGE, "username")), UI_TIMEOUT_MS),
        )
    }

    private fun assertFieldsEmpty() {
        assertTrue("The username field is not empty.", isEmpty(textOf("username"), USERNAME_HINT))
        assertTrue("The password field is not empty.", isEmpty(textOf("password"), PASSWORD_HINT))
    }

    private fun isEmpty(text: String, hint: String) = text.isEmpty() || text == hint

    private fun textOf(field: String): String {
        val node = device.wait(Until.findObject(By.res(TARGET_PACKAGE, field)), UI_TIMEOUT_MS)
        assertNotNull("Example Login has no $field field on screen.", node)
        return node!!.text.orEmpty()
    }

    private fun awaitText(text: String, timeoutMs: Long, what: String, exactMatch: Boolean = true) {
        val selector = if (exactMatch) By.text(text) else By.textContains(text)
        assertTrue("Did not see $what (text \"$text\").", device.wait(Until.hasObject(selector), timeoutMs))
    }

    private fun clickText(text: String) {
        device.wait(Until.findObject(By.text(text)), UI_TIMEOUT_MS)?.click()
            ?: throw AssertionError("No element with the text \"$text\" on screen.")
    }

    private fun installFictionalVault() {
        val stream = instrumentation.context.assets.open(FIXTURE_ASSET)
        stream.use { app.repository.importFrom(it, MASTER_PASSWORD.toByteArray(Charsets.UTF_8)) }
    }

    private fun backUpVault() {
        backupDirectory.deleteRecursively()
        assertTrue(backupDirectory.mkdirs())
        val existing = vaultDirectory.listFiles().orEmpty()
        if (existing.isNotEmpty()) File(backupDirectory, HAD_VAULT_MARKER).writeText("")
        existing.forEach { it.copyRecursively(File(backupDirectory, it.name), overwrite = true) }
    }

    private fun restoreVault() {
        if (!backupDirectory.exists()) return
        vaultDirectory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        if (File(backupDirectory, HAD_VAULT_MARKER).exists()) {
            vaultDirectory.mkdirs()
            backupDirectory.listFiles().orEmpty()
                .filter { it.name != HAD_VAULT_MARKER }
                .forEach { it.copyRecursively(File(vaultDirectory, it.name), overwrite = true) }
        }
        backupDirectory.deleteRecursively()
    }

    private fun restoreService() {
        val saved = savedService ?: return
        if (saved.isEmpty() || saved == "null") {
            shell("settings delete secure $AUTOFILL_SETTING")
        } else {
            shell("settings put secure $AUTOFILL_SETTING $saved")
        }
        assertEquals("The autofill service was not restored.", saved.ifEmpty { "null" }, readService().ifEmpty { "null" })
    }

    private fun readService(): String = shell("settings get secure $AUTOFILL_SETTING").trim()

    private fun shell(command: String): String {
        val descriptor = automation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes().toString(Charsets.UTF_8) }
    }
}
