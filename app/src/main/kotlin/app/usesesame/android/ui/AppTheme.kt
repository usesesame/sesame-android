package app.usesesame.android.ui

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.sesame
import app.usesesame.android.theme.SesameTheme

@Composable
fun SesameAppTheme(activity: ComponentActivity, content: @Composable () -> Unit) {
    val dark = LocalContext.current.sesame.theme.choice.isDark(isSystemInDarkTheme())
    SideEffect {
        val style = if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    SesameTheme(dark = dark, content = content)
}
