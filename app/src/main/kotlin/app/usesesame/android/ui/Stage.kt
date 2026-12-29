package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.generator.Strength
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.StageColors

internal const val DIAL_MARKS = 48
private const val PINS = 4
internal const val LOW_SECONDS = 5

internal fun marksNeedingCare(affected: Int, count: Int): Int {
    val total = count.coerceAtLeast(1)
    return ((affected.toLong() * DIAL_MARKS + total - 1) / total).toInt().coerceAtMost(DIAL_MARKS)
}

@Composable
internal fun Dial(
    marked: Int,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int = R.drawable.ic_keyhole,
    diameter: Dp = 100.dp,
) {
    val turn = rememberEntrance(800)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(diameter).background(StageColors.well, CircleShape),
    ) {
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = (1f - Motion.Glide.transform(turn.value)) * -70f },
        ) {
            val unit = size.width / 160f
            repeat(DIAL_MARKS) { index ->
                rotate(360f * index / DIAL_MARKS) {
                    drawLine(
                        color = if (index < marked) StageColors.gold else StageColors.mark.copy(alpha = 0.42f),
                        start = Offset(center.x, 16f * unit),
                        end = Offset(center.x, 6f * unit),
                        strokeWidth = 3f * unit,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(diameter * 0.58f).background(StageColors.key, CircleShape),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = StageColors.ink,
                modifier = Modifier.size(diameter * 0.28f),
            )
        }
    }
}

internal fun strengthPins(strength: Strength): Int = when (strength) {
    Strength.Weak -> 1
    Strength.Fair -> 2
    Strength.Strong -> 3
    Strength.VeryStrong -> 4
}

@Composable
internal fun Pins(strength: Strength) {
    val set = strengthPins(strength)
    val tone by animateColorAsState(
        targetValue = if (set > 2) StageColors.mark else StageColors.warn,
        animationSpec = tween(Motion.MID),
        label = "pins",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(PINS) { index ->
            val shown by animateFloatAsState(
                targetValue = if (index < set) 1f else 0f,
                animationSpec = tween(Motion.MID, easing = Motion.EaseOut),
                label = "pin",
            )
            Canvas(Modifier.size(width = 6.dp, height = 18.dp)) {
                val tall = size.height * (0.5f + 0.5f * shown)
                drawRoundRect(
                    color = tone.copy(alpha = 0.2f + 0.8f * shown),
                    topLeft = Offset(0f, size.height - tall),
                    size = Size(size.width, tall),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
            }
        }
    }
}

@Composable
internal fun Countdown(secondsLeft: Int, period: Int, modifier: Modifier = Modifier) {
    val colors = SesameTheme.colors
    val low = secondsLeft <= LOW_SECONDS
    val share by animateFloatAsState(
        targetValue = (secondsLeft.toFloat() / period.coerceAtLeast(1)).coerceIn(0f, 1f),
        animationSpec = if (secondsLeft >= period - 1) tween(Motion.MARKER) else tween(1000, easing = LinearEasing),
        label = "countdown",
    )
    val tone by animateColorAsState(
        targetValue = if (low) colors.warn else colors.accentLink,
        animationSpec = tween(Motion.MID),
        label = "tone",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.size(38.dp).semantics { contentDescription = Copy.secondsLeft(secondsLeft) },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 4.dp.toPx()
            val inset = Offset(width / 2, width / 2)
            val area = Size(size.width - width, size.height - width)
            drawArc(colors.fieldBg, 0f, 360f, false, inset, area, style = Stroke(width))
            drawArc(tone, -90f, 360f * share, false, inset, area, style = Stroke(width))
        }
        val size = with(LocalDensity.current) { 12.dp.toSp() }
        Text(
            text = secondsLeft.toString(),
            style = MaterialTheme.typography.labelLarge.copy(fontSize = size, lineHeight = size),
            color = if (low) colors.warn else colors.text,
            modifier = Modifier.clearAndSetSemantics {},
        )
    }
}

@Composable
internal fun StageCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SesameTheme.colors.stage, RoundedCornerShape(Radii.stage))
            .padding(18.dp),
        content = content,
    )
}

@Composable
internal fun Verdict(
    title: String,
    detail: String?,
    marked: Int?,
    @DrawableRes icon: Int = R.drawable.ic_keyhole,
    action: @Composable () -> Unit,
) {
    StageCard {
        BoxWithConstraints {
            val roomForDial = maxWidth >= 270.dp && LocalDensity.current.fontScale < 1.5f
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s4),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = StageColors.ink,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (detail != null) {
                        Text(
                            text = detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = StageColors.inkMuted,
                            modifier = Modifier.padding(top = Spacing.s1),
                        )
                    }
                    action()
                }
                if (marked != null && roomForDial) Dial(marked, icon = icon)
            }
        }
    }
}
