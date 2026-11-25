package app.usesesame.android.autofill

import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegedBrowsersSourceTest {
    private val folder = File("../scripts/privileged-browsers")
    private val list = File(folder, "google-privileged-apps.json")
    private val generator = File("../scripts/generate-privileged-browsers.py")
    private val generated = File("src/main/kotlin/app/usesesame/android/autofill/PrivilegedBrowsers.kt")

    @Test
    fun theCheckedInListMatchesItsDigestFile() {
        val actual = MessageDigest.getInstance("SHA-256").digest(list.readBytes())
            .joinToString("") { "%02x".format(it) }
        val expected = File(folder, "google-privileged-apps.json.sha256")
            .readText().trim().split(Regex("\\s+")).first()
        assertEquals(expected, actual)
    }

    @Test
    fun theGeneratedKotlinIsWhatTheGeneratorWritesFromTheCheckedInList() {
        val output = File.createTempFile("privileged-browsers", ".kt")
        try {
            val process = ProcessBuilder("python3", "-I", generator.path, "--output", output.path)
                .redirectErrorStream(true)
                .start()
            val log = process.inputStream.bufferedReader().readText()
            assertTrue("the generator did not finish", process.waitFor(60, TimeUnit.SECONDS))
            assertEquals(log, 0, process.exitValue())
            assertEquals(generated.readText(), output.readText())
        } finally {
            output.delete()
        }
    }
}
