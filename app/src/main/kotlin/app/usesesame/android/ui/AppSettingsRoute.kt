package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.sesame
import app.usesesame.android.settings.AutoLockChoice
import app.usesesame.android.settings.ThemeChoice
import app.usesesame.android.theme.Spacing

private val bundledLicences = listOf(
    "Fraunces" to "OFL-Fraunces.txt",
    "Schibsted Grotesk" to "OFL-SchibstedGrotesk.txt",
    "Spline Sans Mono" to "OFL-SplineSansMono.txt",
    "EFF word list" to "CC-BY-3.0-US-EFF-Wordlist.txt",
)

@Composable
fun AppSettingsRoute(onBack: () -> Unit) {
    val app = LocalContext.current.sesame
    var licence by remember { mutableStateOf<Pair<String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val back = { if (licence != null) licence = null else onBack() }
    BackHandler(onBack = back)
    val selected = licence
    if (selected != null) {
        val text = remember(selected) {
            runCatching { app.assets.open("licenses/${selected.second}").bufferedReader().use { it.readText() } }
                .getOrDefault("Sesame could not open this licence.")
        }
        PageScreen(header = { PageHeader(selected.first, onBack = back) }) {
            BodyText(text)
            Spacer(Modifier.height(Spacing.s5))
        }
        return
    }
    PageScreen(header = { PageHeader(Copy.APP_SETTINGS, onBack = back) }) {
        SettingTitle("Theme")
        Segments(ThemeChoice.entries, app.theme.choice, { it.label }, "Theme", onSelect = { choice ->
            error = if (app.theme.select(choice)) null else "Sesame could not save this setting."
        })
        SettingTitle("Auto-lock")
        Segments(AutoLockChoice.entries, app.settings.choice, { it.label }, "Auto-lock", onSelect = { choice ->
            if (app.settings.select(choice)) {
                app.sessions.setIdleTimeoutMs(choice.milliseconds)
                error = null
            } else {
                error = "Sesame could not save this setting."
            }
        })
        MetaText(
            "Lock after this time without activity. Turning the screen off always locks the vault.",
            Modifier.padding(top = Spacing.s2),
        )
        ErrorText(error)
        SettingTitle("Licences")
        CardList(bundledLicences) { entry -> NavigationRow(entry.first, { licence = entry }) }
        Spacer(Modifier.height(Spacing.s5))
    }
}

@Composable
private fun SettingTitle(text: String) {
    SectionLabel(text, Modifier.padding(top = Spacing.s5, bottom = Spacing.s3))
}
