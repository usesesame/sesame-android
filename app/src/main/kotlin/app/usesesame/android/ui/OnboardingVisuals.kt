package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing

private val LineIconSize = 22.dp
private const val SETUP_STEPS = 3

@Composable
fun SesameMark(modifier: Modifier = Modifier, size: Dp = 88.dp) {
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        rise.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    Image(
        painter = painterResource(R.drawable.ic_sesame_mark),
        contentDescription = null,
        modifier = modifier
            .size(size)
            .graphicsLayer {
                val value = rise.value
                alpha = value.coerceIn(0f, 1f)
                scaleX = 0.8f + 0.2f * value
                scaleY = 0.8f + 0.2f * value
                translationY = (1f - value) * 24.dp.toPx()
            },
    )
}

@Composable
fun IconLine(
    @DrawableRes icon: Int,
    text: String,
    modifier: Modifier = Modifier,
    order: Int = 0,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .arrival(rememberArrival(order)),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = SesameTheme.colors.accentLink,
            modifier = Modifier.size(LineIconSize),
        )
        Spacer(Modifier.width(Spacing.s4))
        BodyText(text, Modifier.weight(1f))
    }
}

@Composable
fun StepProgress(step: Int, modifier: Modifier = Modifier) {
    val colors = SesameTheme.colors
    val label = Copy.setupStep(step)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = label },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        ) {
            repeat(SETUP_STEPS) { index ->
                val reached = index < step
                Box(
                    Modifier
                        .weight(1f)
                        .height(4.dp)
                        .background(
                            if (reached) colors.accent else colors.borderSoft,
                            RoundedCornerShape(Radii.pill),
                        ),
                )
            }
        }
        Spacer(Modifier.width(Spacing.s3))
        MetaText(label, Modifier.clearAndSetSemantics {})
    }
}

@Composable
fun ReadyCheck(modifier: Modifier = Modifier, diameter: Dp = 96.dp) {
    val colors = SesameTheme.colors
    val ring = remember { Animatable(0f) }
    val tick = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        ring.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        tick.animateTo(1f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
    }
    Canvas(modifier.size(diameter)) {
        val stroke = diameter.toPx() * 0.06f
        val inset = stroke / 2f
        drawArc(
            color = colors.accent,
            startAngle = -90f,
            sweepAngle = 360f * ring.value,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(size.width - stroke, size.height - stroke),
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
        val w = size.width
        val h = size.height
        val check = Path().apply {
            moveTo(w * 0.30f, h * 0.52f)
            lineTo(w * 0.44f, h * 0.66f)
            lineTo(w * 0.71f, h * 0.38f)
        }
        val measure = PathMeasure().apply { setPath(check, false) }
        val partial = Path()
        measure.getSegment(0f, measure.length * tick.value, partial, true)
        drawPath(
            path = partial,
            color = colors.accent,
            style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun NextStepRow(
    @DrawableRes icon: Int,
    title: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    detail: String? = null,
    order: Int = 0,
) {
    if (onClick == null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .arrival(rememberArrival(order)),
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = SesameTheme.colors.ok,
                modifier = Modifier.size(LineIconSize),
            )
            Spacer(Modifier.width(Spacing.s4))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = SesameTheme.colors.text)
                if (detail != null) MetaText(detail)
            }
        }
        return
    }
    NavigationRow(
        label = title,
        onClick = onClick,
        modifier = modifier.arrival(rememberArrival(order)),
        detail = detail,
        icon = icon,
    )
}

@Composable
private fun rememberArrival(order: Int): Animatable<Float, *> {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        shown.animateTo(1f, tween(durationMillis = 320, delayMillis = 80 * order, easing = FastOutSlowInEasing))
    }
    return shown
}

private fun Modifier.arrival(shown: Animatable<Float, *>): Modifier = graphicsLayer {
    alpha = shown.value
    translationY = (1f - shown.value) * 12.dp.toPx()
}
