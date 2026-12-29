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
    val sm = 6.dp
    val md = 10.dp
    val key = 11.dp
    val avatar = 12.dp
    val menu = 16.dp
    val card = 17.dp
    val sheet = 18.dp
    val stage = 20.dp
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
    val heading = 16.sp
    val title = 22.sp
    val page = 26.sp
    val display = 34.sp
}

object Weights {
    const val REGULAR = 400
    const val MEDIUM = 530
    const val BOLD = 640
}

@Immutable
class SesameColors(
    val frame: Color,
    val frameInk: Color,
    val frameInkMuted: Color,
    val frameKey: Color,
    val frameMark: Color,
    val sheet: Color,
    val pane: Color,
    val paneField: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val cardEdge: Color,
    val text: Color,
    val textSoft: Color,
    val textMuted: Color,
    val border: Color,
    val borderSoft: Color,
    val borderInput: Color,
    val fieldBg: Color,
    val fieldFocus: Color,
    val fieldRing: Color,
    val wash: Color,
    val key: Color,
    val soft: Color,
    val softPress: Color,
    val off: Color,
    val offInk: Color,
    val gold: Color,
    val goldPress: Color,
    val goldInk: Color,
    val star: Color,
    val accent: Color,
    val accentLink: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val switchOff: Color,
    val switchOn: Color,
    val danger: Color,
    val dangerFill: Color,
    val dangerPress: Color,
    val onDanger: Color,
    val warn: Color,
    val ok: Color,
    val stage: Color,
    val toast: Color,
    val coverShade: Color,
    val hall: Color,
    val steps: List<Color>,
)

val LightColors = SesameColors(
    frame = Color(0xFF143326),
    frameInk = Color(0xFFEEF5EA),
    frameInkMuted = Color(0xFFB2C8B9),
    frameKey = Color(0xFF24513D),
    frameMark = Color(0xFFF5C64F),
    sheet = Color(0xFFF6F9F2),
    pane = Color(0xFFEDF2E7),
    paneField = Color(0xFFDDE6D5),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFFFFFFF),
    cardEdge = Color(0x0E183A2A),
    text = Color(0xFF12221A),
    textSoft = Color(0xFF43544A),
    textMuted = Color(0xFF57675D),
    border = Color(0x2B183A2A),
    borderSoft = Color(0x1A183A2A),
    borderInput = Color(0xFF7D8E84),
    fieldBg = Color(0xFFE5ECDF),
    fieldFocus = Color(0xFFFFFFFF),
    fieldRing = Color(0xFF5C9778),
    wash = Color(0x2123573F),
    key = Color(0xFFFBFDF9),
    soft = Color(0xFFE6EDE1),
    softPress = Color(0xFFCDDAC6),
    off = Color(0xFFEFF3EC),
    offInk = Color(0xFF97A59B),
    gold = Color(0xFFF5C449),
    goldPress = Color(0xFFE6B132),
    goldInk = Color(0xFF2A2004),
    star = Color(0xFFA8730C),
    accent = Color(0xFF23573F),
    accentLink = Color(0xFF23573F),
    accentSoft = Color(0xFFDCEBD6),
    onAccent = Color(0xFFF8FCF3),
    switchOff = Color(0xFFBCCABD),
    switchOn = Color(0xFF23573F),
    danger = Color(0xFFAB342B),
    dangerFill = Color(0xFFB43C32),
    dangerPress = Color(0xFFBC5047),
    onDanger = Color(0xFFFFFFFF),
    warn = Color(0xFF97431C),
    ok = Color(0xFF23694A),
    stage = Color(0xFF143326),
    toast = Color(0xFFE7EFE0),
    coverShade = Color.Transparent,
    hall = Color(0xFF143326),
    steps = listOf(Color(0xFF2F6A50), Color(0xFF285C45), Color(0xFF214F3B), Color(0xFF1A4231)),
)

val DarkColors = SesameColors(
    frame = Color(0xFF070F0B),
    frameInk = Color(0xFFE8F0E6),
    frameInkMuted = Color(0xFF97AB9E),
    frameKey = Color(0xFF1B2C23),
    frameMark = Color(0xFFF5C64F),
    sheet = Color(0xFF111B16),
    pane = Color(0xFF0C1511),
    paneField = Color(0xFF1A2720),
    surface = Color(0xFF1A2720),
    surfaceRaised = Color(0xFF1F2E26),
    cardEdge = Color(0x29000000),
    text = Color(0xFFEDF3EA),
    textSoft = Color(0xFFB7C5BB),
    textMuted = Color(0xFF99AA9F),
    border = Color(0x24E4F6E8),
    borderSoft = Color(0x13E4F6E8),
    borderInput = Color(0xFF72877A),
    fieldBg = Color(0xFF0B1410),
    fieldFocus = Color(0xFF0C1511),
    fieldRing = Color(0xFF6FAE8C),
    wash = Color(0x1AE4F6E8),
    key = Color(0xFF293A31),
    soft = Color(0xFF2A3B32),
    softPress = Color(0xFF243229),
    off = Color(0xFF202D26),
    offInk = Color(0xFF6B7C71),
    gold = Color(0xFFF2C14B),
    goldPress = Color(0xFFDCAB37),
    goldInk = Color(0xFF2A2004),
    star = Color(0xFFF2C55A),
    accent = Color(0xFF327656),
    accentLink = Color(0xFF8BD0A9),
    accentSoft = Color(0xFF1C3B2D),
    onAccent = Color(0xFFF8FCF3),
    switchOff = Color(0xFF4A5E52),
    switchOn = Color(0xFF46A077),
    danger = Color(0xFFF29D92),
    dangerFill = Color(0xFFB4473D),
    dangerPress = Color(0xFFBC5950),
    onDanger = Color(0xFF241917),
    warn = Color(0xFFEDA87A),
    ok = Color(0xFF8BD0A9),
    stage = Color(0xFF17402E),
    toast = Color(0xFF2A3E33),
    coverShade = Color(0x330C1813),
    hall = Color(0xFF070F0B),
    steps = listOf(Color(0xFF1C3A2C), Color(0xFF162F23), Color(0xFF10241A), Color(0xFF0B1A13)),
)

val AvatarInk = Color(0xFFFFFDF6)

val AvatarTones = listOf(
    Color(0xFF8A6212),
    Color(0xFF26614A),
    Color(0xFF236678),
    Color(0xFFA34E2C),
    Color(0xFF5D6A26),
    Color(0xFF74466F),
    Color(0xFF99404B),
    Color(0xFF475A80),
    Color(0xFF5C5196),
    Color(0xFF7B5433),
    Color(0xFF52616B),
    Color(0xFF82365A),
)

object StageColors {
    val gold = Color(0xFFF5C64F)
    val ink = Color(0xFFF4F9EF)
    val inkMuted = Color(0xFFB2C8B9)
    val well = Color(0x33000000)
    val key = Color(0xFF26533F)
    val mark = Color(0xFF8FD3AB)
    val warn = Color(0xFFF3B183)
    val soft = Color(0x21EEFAF0)
    val softPress = Color(0x17EEFAF0)
}
