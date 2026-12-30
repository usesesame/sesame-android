package app.usesesame.android.theme

import androidx.compose.foundation.LocalIndication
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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.usesesame.android.R

private val LocalSesameColors = staticCompositionLocalOf { LightColors }

private fun variableFamily(
    resId: Int,
    weights: List<Int>,
    vararg extraAxes: FontVariation.Setting,
) = FontFamily(
    weights.map { weight ->
        Font(
            resId = resId,
            weight = FontWeight(weight),
            variationSettings = FontVariation.Settings(
                FontVariation.weight(weight),
                *extraAxes,
            ),
        )
    },
)

object SesameFonts {
    val ui: FontFamily = variableFamily(
        R.font.schibsted_grotesk,
        listOf(Weights.REGULAR, Weights.MEDIUM, Weights.BOLD),
    )
    val display: FontFamily = variableFamily(
        R.font.fraunces,
        listOf(Weights.REGULAR),
        FontVariation.Setting("opsz", TypeSize.page.value),
        FontVariation.Setting("SOFT", 40f),
        FontVariation.Setting("WONK", 0f),
    )
    val code: FontFamily = variableFamily(
        R.font.spline_sans_mono,
        listOf(Weights.REGULAR, Weights.MEDIUM, Weights.BOLD),
    )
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
    displaySmall = style(TypeSize.display, 39.sp, Weights.REGULAR, SesameFonts.display),
    headlineMedium = style(TypeSize.page, 32.sp, Weights.REGULAR, SesameFonts.display),
    headlineSmall = style(TypeSize.page, 32.sp, Weights.REGULAR, SesameFonts.display),
    titleLarge = style(TypeSize.title, 28.sp, Weights.REGULAR, SesameFonts.display),
    titleMedium = style(TypeSize.heading, 22.sp, Weights.BOLD),
    titleSmall = style(TypeSize.body, 22.sp, Weights.MEDIUM),
    bodyLarge = style(TypeSize.body, 22.sp, Weights.REGULAR),
    bodyMedium = style(TypeSize.body, 22.sp, Weights.REGULAR),
    bodySmall = style(TypeSize.meta, 18.sp, Weights.REGULAR),
    labelLarge = style(TypeSize.body, 20.sp, Weights.BOLD),
    labelMedium = style(TypeSize.meta, 18.sp, Weights.MEDIUM),
    labelSmall = style(TypeSize.label, 16.sp, Weights.MEDIUM),
)

private fun rowFeel(colors: SesameColors) =
    PressFeel(0.985f, colors.fieldRing, colors.wash, Radii.key, Spacing.s2)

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
            secondary = colors.soft,
            onSecondary = colors.text,
            background = colors.sheet,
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
            secondary = colors.soft,
            onSecondary = colors.text,
            background = colors.sheet,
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
        MaterialTheme(colorScheme = scheme, typography = SesameTypography) {
            CompositionLocalProvider(LocalIndication provides rowFeel(colors), content = content)
        }
    }
}
