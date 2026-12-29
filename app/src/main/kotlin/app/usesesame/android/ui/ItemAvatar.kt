package app.usesesame.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.AvatarInk
import app.usesesame.android.theme.AvatarTones
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.ItemKind
import java.util.Locale

private const val TONE_SEED = 44
private const val TONE_FACTOR = 163
private const val TONE_MODULUS = 65_521

internal fun avatarTone(title: String): Int =
    title.lowercase(Locale.ROOT).encodeToByteArray().fold(TONE_SEED) { sum, byte ->
        sum * TONE_FACTOR % TONE_MODULUS + (byte.toInt() and 0xFF)
    } % AvatarTones.size

internal fun initials(title: String): String =
    title.split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .take(2)
        .joinToString("") { word -> String(Character.toChars(word.codePointAt(0))) }
        .uppercase(Locale.ROOT)

@Composable
fun ItemAvatar(title: String, kind: ItemKind, modifier: Modifier = Modifier, size: Dp = 38.dp, back: Color? = null) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(size)
            .background(back ?: AvatarTones[avatarTone(title)], RoundedCornerShape(Radii.avatar))
            .semantics { contentDescription = Copy.kindLabel(kind) },
    ) {
        if (kind == ItemKind.Login) {
            val letters = with(LocalDensity.current) { (size * 0.34f).toSp() }
            Text(
                text = initials(title),
                style = MaterialTheme.typography.labelLarge.copy(fontSize = letters, lineHeight = letters),
                color = AvatarInk,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {},
            )
        } else {
            Icon(
                painter = painterResource(kindIcon(kind)),
                contentDescription = null,
                tint = AvatarInk,
                modifier = Modifier.size(size * 0.47f),
            )
        }
    }
}

@Composable
internal fun ItemTitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = SesameTheme.colors.text,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotEmpty()) MetaText(subtitle, Modifier.padding(top = 1.dp))
    }
}
