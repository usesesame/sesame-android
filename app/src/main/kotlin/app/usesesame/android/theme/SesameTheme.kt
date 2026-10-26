package app.usesesame.android.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private val LocalSesameColors = staticCompositionLocalOf { LightColors }

object SesameFonts {
    val ui: FontFamily = FontFamily.SansSerif
    val display: FontFamily = FontFamily.SansSerif
    val code: FontFamily = FontFamily.Monospace
}

object SesameTheme {
    val colors: SesameColors
        @Composable
        @ReadOnlyComposable
        get() = LocalSesameColors.current
}

private fun style(
    size: TextUnit,
    lineHeight: TextUnit,
    weight: Int,
    family: FontFamily = SesameFonts.ui,
) = TextStyle(
    fontFamily = family,
    fontSize = size,
    lineHeight = lineHeight,
    fontWeight = FontWeight(weight),
)

val SesameTypography = Typography(
    displaySmall = style(TypeSize.display, 36.sp, Weights.MEDIUM, SesameFonts.display),
    headlineMedium = style(TypeSize.display, 36.sp, Weights.MEDIUM, SesameFonts.display),
    headlineSmall = style(TypeSize.title, 30.sp, Weights.MEDIUM, SesameFonts.display),
    titleLarge = style(TypeSize.title, 30.sp, Weights.MEDIUM, SesameFonts.display),
    titleMedium = style(TypeSize.heading, 24.sp, Weights.MEDIUM),
    titleSmall = style(TypeSize.body, 22.sp, Weights.MEDIUM),
    bodyLarge = style(TypeSize.body, 22.sp, Weights.REGULAR),
    bodyMedium = style(TypeSize.body, 22.sp, Weights.REGULAR),
    bodySmall = style(TypeSize.meta, 18.sp, Weights.REGULAR),
    labelLarge = style(TypeSize.body, 20.sp, Weights.MEDIUM),
    labelMedium = style(TypeSize.meta, 18.sp, Weights.MEDIUM),
    labelSmall = style(TypeSize.label, 16.sp, Weights.MEDIUM),
)

@Composable
fun SesameTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (dark) DarkColors else LightColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            secondary = colors.secondaryButton,
            onSecondary = colors.text,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.fieldBg,
            onSurfaceVariant = colors.textMuted,
            outline = colors.borderInput,
            outlineVariant = colors.border,
            error = colors.danger,
            onError = colors.onDanger,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            secondary = colors.secondaryButton,
            onSecondary = colors.text,
            background = colors.bg,
            onBackground = colors.text,
            surface = colors.surface,
            onSurface = colors.text,
            surfaceVariant = colors.fieldBg,
            onSurfaceVariant = colors.textMuted,
            outline = colors.borderInput,
            outlineVariant = colors.border,
            error = colors.danger,
            onError = colors.onDanger,
        )
    }
    CompositionLocalProvider(LocalSesameColors provides colors) {
        MaterialTheme(colorScheme = scheme, typography = SesameTypography, content = content)
    }
}
