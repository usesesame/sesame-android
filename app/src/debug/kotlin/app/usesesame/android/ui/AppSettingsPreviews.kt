package app.usesesame.android.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import app.usesesame.android.theme.SesameTheme

@Composable
private fun AppSettingsPreview(dark: Boolean, fontScale: Float) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        SesameTheme(dark = dark) { AppSettingsRoute {} }
    }
}

@Preview
@Composable
fun AppSettingsLight() = AppSettingsPreview(false, 1f)

@Preview
@Composable
fun AppSettingsDark() = AppSettingsPreview(true, 1f)

@Preview
@Composable
fun AppSettingsLarge() = AppSettingsPreview(false, 2f)
