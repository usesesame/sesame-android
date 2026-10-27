package app.usesesame.android.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Spacing {
    val s1 = 4.dp
    val s2 = 8.dp
    val s3 = 12.dp
    val s4 = 16.dp
    val s5 = 24.dp
    val s6 = 32.dp
    val s7 = 40.dp
}

object Radii {
    val sm = 4.dp
    val md = 8.dp
    val lg = 12.dp
    val pill = 999.dp
}

object ControlSize {
    val md = 40.dp
    val lg = 48.dp
}

object TypeSize {
    val label = 12.sp
    val meta = 13.sp
    val body = 15.sp
    val heading = 18.sp
    val title = 24.sp
    val display = 30.sp
}

object Weights {
    const val REGULAR = 400
    const val MEDIUM = 550
    const val BOLD = 650
}

@Immutable
class SesameColors(
    val bg: Color,
    val surface: Color,
    val textHeading: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val border: Color,
    val borderStrong: Color,
    val borderSoft: Color,
    val borderInput: Color,
    val fieldBg: Color,
    val secondaryButton: Color,
    val accent: Color,
    val accentLink: Color,
    val onAccent: Color,
    val focusRing: Color,
    val danger: Color,
    val dangerTint: Color,
    val onDanger: Color,
    val ok: Color,
    val chipBg: Color,
)

val LightColors = SesameColors(
    bg = Color(0xFFF6F4EE),
    surface = Color(0xFFFFFEFA),
    textHeading = Color(0xFF273329),
    text = Color(0xFF334136),
    textMuted = Color(0xFF5D695E),
    textFaint = Color(0xFF677166),
    border = Color(0xFFCBCEC8),
    borderStrong = Color(0xFFB9BDB6),
    borderSoft = Color(0xFFE1E2DC),
    borderInput = Color(0xFF878E85),
    fieldBg = Color(0xFFF3F3EE),
    secondaryButton = Color(0xFFF1F1EC),
    accent = Color(0xFF2E4735),
    accentLink = Color(0xFF3E6047),
    onAccent = Color(0xFFFFFDF6),
    focusRing = Color(0xFF27613A),
    danger = Color(0xFFA63F35),
    dangerTint = Color(0xFFFFE6E0),
    onDanger = Color(0xFFFFFDF6),
    ok = Color(0xFF4F7757),
    chipBg = Color(0xFFEDF4E9),
)

val DarkColors = SesameColors(
    bg = Color(0xFF16150E),
    surface = Color(0xFF201E15),
    textHeading = Color(0xFFE9EFE1),
    text = Color(0xFFD2DAC8),
    textMuted = Color(0xFF9AA595),
    textFaint = Color(0xFF8D9989),
    border = Color(0xFF45483C),
    borderStrong = Color(0xFF52574A),
    borderSoft = Color(0xFF36372C),
    borderInput = Color(0xFF666D60),
    fieldBg = Color(0xFF2B2920),
    secondaryButton = Color(0xFF302F25),
    accent = Color(0xFF3D6A4B),
    accentLink = Color(0xFF83BD90),
    onAccent = Color(0xFFF1F7EC),
    focusRing = Color(0xFF91C79D),
    danger = Color(0xFFE59084),
    dangerTint = Color(0xFF3A221D),
    onDanger = Color(0xFF241917),
    ok = Color(0xFF9CC9A4),
    chipBg = Color(0xFF232C22),
)
