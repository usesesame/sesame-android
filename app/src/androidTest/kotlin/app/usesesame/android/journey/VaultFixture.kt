package app.usesesame.android.journey

import android.app.Instrumentation
import app.usesesame.android.sesame
import java.io.File

internal const val MASTER_PASSWORD = "fictional-otter-meadow-42"
private const val ISOLATED_PACKAGE = "app.usesesame.passwords.journey"
private const val FIXTURE_ASSET = "fictional-3.sesame"

internal class VaultFixture(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val app = context.sesame

    private fun clear() {
        check(context.packageName == ISOLATED_PACKAGE) { "Journey tests require the isolated test application." }
        app.sessions.lock()
        val directory = File(app.repository.vaultPath).parentFile!!
        directory.listFiles().orEmpty().forEach { check(it.deleteRecursively()) }
    }

    fun replaceWithFictionalVault() {
        clear()
        instrumentation.context.assets.open(FIXTURE_ASSET).use {
            app.repository.importFrom(it, MASTER_PASSWORD.toByteArray(Charsets.UTF_8))
        }
        app.sessions.lock()
    }

    fun restore() = clear()
}
