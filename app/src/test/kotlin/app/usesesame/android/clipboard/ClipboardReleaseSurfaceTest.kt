package app.usesesame.android.clipboard

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClipboardReleaseSurfaceTest {
    @Test
    fun debugOnlyClipboardPartsStayOutOfTheMainSourceSet() {
        val module = moduleDirectory()
        val manifest = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File(module, "src/main/AndroidManifest.xml"))
        val receivers = manifest.getElementsByTagName("receiver")
        assertTrue(receivers.length >= 1)
        for (index in 0 until receivers.length) {
            val receiver = receivers.item(index) as org.w3c.dom.Element
            val name = receiver.getAttribute("android:name")
            assertEquals(name, "false", receiver.getAttribute("android:exported"))
            assertEquals(name, "", receiver.getAttribute("android:process"))
            assertEquals(name, 0, receiver.getElementsByTagName("intent-filter").length)
            assertFalse(name, name.contains("Probe"))
        }
        val mainText = File(module, "src/main").walkTopDown().filter { it.isFile }
            .filter { it.extension == "kt" || it.extension == "xml" }
            .joinToString("\n") { it.readText() }
        assertFalse(mainText.contains("ClipboardProbeReceiver"))
        assertFalse(mainText.contains("CLIPBOARD_PROBE"))
        assertFalse(mainText.contains("clipprobe"))
        assertTrue(File(module, "src/debug/kotlin/app/usesesame/android/clipboard/ClipboardProbeReceiver.kt").isFile)
        val alarm = File(module, "src/main/kotlin/app/usesesame/android/clipboard/ClipboardClearAlarm.kt").readText()
        assertTrue(alarm.contains("PendingIntent.FLAG_IMMUTABLE"))
        assertFalse(alarm.contains("putExtra"))
        assertFalse(alarm.contains("setAction"))
    }

    private fun moduleDirectory(): File {
        val here = File(System.getProperty("user.dir"))
        return listOf(here, File(here, "app")).first { File(it, "src/main/AndroidManifest.xml").isFile }
    }
}
