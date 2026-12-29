package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private const val COPIED_MS = 1600L

class KeyColors(val rest: Color, val pressed: Color, val ink: Color)

@Composable
internal fun goldKey() = with(SesameTheme.colors) { KeyColors(gold, goldPress, goldInk) }

@Composable
internal fun dangerKey() = with(SesameTheme.colors) { KeyColors(dangerFill, dangerPress, Color.White) }

@Composable
internal fun softKey() = with(SesameTheme.colors) { KeyColors(soft, softPress, text) }

@Composable
internal fun Key(
    onClick: () -> Unit,
    colors: KeyColors,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    minWidth: Dp = ControlSize.lg,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.s5, vertical = Spacing.s2),
    content: @Composable RowScope.(ink: Color) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val theme = SesameTheme.colors
    val back by animateColorAsState(
        targetValue = when {
            !enabled -> theme.off
            pressed -> colors.pressed
            else -> colors.rest
        },
        animationSpec = tween(if (pressed) Motion.PRESS else Motion.FAST),
        label = "key",
    )
    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clickable(source, PressFeel(0.98f, theme.fieldRing), enabled, role = Role.Button, onClick = onClick)
            .background(back, RoundedCornerShape(Radii.key))
            .defaultMinSize(minWidth = minWidth, minHeight = ControlSize.lg)
            .padding(contentPadding),
    ) {
        content(if (enabled) colors.ink else theme.offInk)
    }
}

@Composable
internal fun KeyLabel(text: String, ink: Color) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = ink, textAlign = TextAlign.Center)
}

@Composable
internal fun IconKey(
    @DrawableRes icon: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = SesameTheme.colors.textSoft,
    turn: Float = 0f,
) {
    val colors = SesameTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(ControlSize.lg)
            .clickable(
                interactionSource = null,
                indication = PressFeel(0.94f, colors.fieldRing, tint.copy(alpha = 0.13f)),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = if (enabled) tint else colors.offInk,
            modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

@Composable
internal fun rememberCopied(onCopy: () -> Unit): Pair<Boolean, () -> Unit> {
    var presses by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(presses) {
        if (presses == 0) return@LaunchedEffect
        copied = true
        delay(COPIED_MS)
        copied = false
    }
    return copied to {
        presses += 1
        onCopy()
    }
}

@Composable
internal fun CopyGlyph(copied: Boolean, modifier: Modifier = Modifier) {
    if (copied) {
        Icon(
            painter = painterResource(R.drawable.ic_check),
            contentDescription = null,
            tint = SesameTheme.colors.ok,
            modifier = modifier.size(20.dp).tickIn(),
        )
    } else {
        Icon(
            painter = painterResource(R.drawable.ic_copy),
            contentDescription = null,
            tint = SesameTheme.colors.textSoft,
            modifier = modifier.size(20.dp),
        )
    }
}

@Composable
internal fun CopyKey(description: String, onCopy: () -> Unit) {
    val (copied, copy) = rememberCopied(onCopy)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(ControlSize.lg)
            .clickable(role = Role.Button, onClick = copy)
            .semantics { contentDescription = description },
    ) { CopyGlyph(copied) }
}

@Composable
internal fun Card(
    modifier: Modifier = Modifier,
    padding: Dp = Spacing.s4,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SesameTheme.colors
    val shape = RoundedCornerShape(Radii.card)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.cardEdge, shape)
            .padding(horizontal = padding),
        content = content,
    )
}

@Composable
internal fun <T> CardList(rows: List<T>, modifier: Modifier = Modifier, row: @Composable (T) -> Unit) {
    Card(modifier) {
        rows.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider(color = SesameTheme.colors.borderSoft)
            row(entry)
        }
    }
}

@Composable
internal fun <T> Segments(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    description: String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SesameTheme.colors
    val place by animateFloatAsState(
        targetValue = options.indexOf(selected).coerceAtLeast(0).toFloat(),
        animationSpec = tween(Motion.MARKER, easing = Motion.Glide),
        label = "segment",
    )
    var spots by remember { mutableStateOf(emptyList<Rect>()) }
    Layout(
        content = {
            options.forEach { option ->
                val chosen = option == selected
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .selectable(
                            selected = chosen,
                            interactionSource = null,
                            indication = PressFeel(0.96f, colors.fieldRing),
                            role = Role.RadioButton,
                            onClick = { onSelect(option) },
                        )
                        .heightIn(min = 40.dp)
                        .padding(horizontal = Spacing.s2, vertical = Spacing.s1),
                ) {
                    Text(
                        text = label(option),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight(Weights.BOLD)),
                        color = if (chosen) colors.text else colors.textSoft,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .background(colors.fieldBg, RoundedCornerShape(Radii.avatar))
            .padding(Spacing.s1)
            .drawBehind {
                val from = spots.getOrNull(floor(place).toInt()) ?: return@drawBehind
                val to = spots.getOrNull(ceil(place).toInt()) ?: from
                val spot = lerp(from, to, place - floor(place))
                drawRoundRect(colors.key, spot.topLeft, spot.size, CornerRadius(9.dp.toPx()))
            }
            .selectableGroup()
            .semantics { contentDescription = description },
    ) { measurables, constraints ->
        val natural = measurables.map { it.maxIntrinsicWidth(Constraints.Infinity) }
        val spare = constraints.maxWidth - natural.sum()
        val stacked = spare < 0
        val widths = segmentWidths(natural, constraints.maxWidth)
        val height = measurables.mapIndexed { index, item -> item.minIntrinsicHeight(widths[index]) }.max()
        val placed = measurables.mapIndexed { index, item -> item.measure(Constraints.fixed(widths[index], height)) }
        layout(constraints.maxWidth, if (stacked) height * placed.size else height) {
            var x = 0
            var y = 0
            spots = placed.map { item ->
                item.placeRelative(x, y)
                val left = if (layoutDirection == LayoutDirection.Ltr) {
                    x
                } else {
                    constraints.maxWidth - x - item.width
                }
                val spot = Rect(
                    left.toFloat(),
                    y.toFloat(),
                    (left + item.width).toFloat(),
                    (y + item.height).toFloat(),
                )
                if (stacked) y += item.height else x += item.width
                spot
            }
        }
    }
}

internal fun segmentWidths(natural: List<Int>, available: Int): List<Int> {
    if (natural.sum() > available) return natural.map { available }
    val even = available / natural.size
    if (natural.all { it <= even }) return natural.map { even }
    val extra = (available - natural.sum()) / natural.size
    return natural.map { it + extra }
}

@Composable
internal fun SwitchMark(checked: Boolean, enabled: Boolean) {
    val colors = SesameTheme.colors
    val track by animateColorAsState(
        targetValue = if (checked) colors.switchOn else colors.switchOff,
        animationSpec = tween(Motion.FAST),
        label = "track",
    )
    val place by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = tween(Motion.MID, easing = Motion.EaseOut),
        label = "knob",
    )
    val forward = LocalLayoutDirection.current == LayoutDirection.Ltr
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.5f }
            .size(width = 44.dp, height = 26.dp)
            .background(track, CircleShape)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .graphicsLayer {
                    val travel = 18.dp.toPx() * place
                    translationX = if (forward) travel else -travel
                }
                .size(20.dp)
                .shadow(1.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

@Composable
internal fun CheckMark(checked: Boolean, modifier: Modifier = Modifier, round: Boolean = false) {
    val colors = SesameTheme.colors
    val shape = if (round) CircleShape else RoundedCornerShape(7.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(20.dp)
            .then(
                if (checked) {
                    Modifier.background(colors.accent, shape)
                } else {
                    Modifier.border(1.5.dp, colors.borderInput, shape)
                },
            ),
    ) {
        if (checked) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(14.dp).tickIn(),
            )
        }
    }
}

@Composable
internal fun CheckKey(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .toggleable(
                value = checked,
                interactionSource = null,
                indication = PressFeel(0.98f, colors.fieldRing, colors.wash),
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onChange,
            )
            .background(colors.soft, RoundedCornerShape(Radii.avatar))
            .heightIn(min = ControlSize.lg)
            .padding(horizontal = 11.dp, vertical = Spacing.s2),
    ) {
        CheckMark(checked)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (checked) colors.text else colors.textSoft,
        )
    }
}

@Composable
internal fun Stepper(
    value: Int,
    range: IntRange,
    fewer: String,
    more: String,
    onChange: (Int) -> Unit,
) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.background(colors.fieldBg, RoundedCornerShape(13.dp)),
    ) {
        StepKey(R.drawable.ic_minus, fewer, value > range.first) { onChange(value - 1) }
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.labelLarge,
            color = colors.text,
            textAlign = TextAlign.Center,
            modifier = Modifier.defaultMinSize(minWidth = 28.dp),
        )
        StepKey(R.drawable.ic_plus, more, value < range.last) { onChange(value + 1) }
    }
}

@Composable
private fun StepKey(@DrawableRes icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(ControlSize.lg)
            .clickable(
                interactionSource = null,
                indication = PressFeel(0.94f, colors.fieldRing),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(6.dp)
            .background(colors.key, RoundedCornerShape(9.dp)),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            tint = if (enabled) colors.text else colors.offInk,
            modifier = Modifier.size(16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NumberSlider(value: Int, range: IntRange, description: String, onChange: (Int) -> Unit) {
    val colors = SesameTheme.colors
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val swell by animateFloatAsState(
        targetValue = if (pressed) 1.1f else 1f,
        animationSpec = tween(Motion.FAST, easing = Motion.EaseOut),
        label = "slider",
    )
    Slider(
        value = value.toFloat(),
        onValueChange = { moved -> moved.roundToInt().let { if (it != value) onChange(it) } },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = range.last - range.first - 1,
        interactionSource = source,
        thumb = {
            Box(
                Modifier
                    .size(26.dp)
                    .graphicsLayer {
                        scaleX = swell
                        scaleY = swell
                    }
                    .shadow(3.dp, CircleShape)
                    .background(Color.White, CircleShape),
            )
        },
        track = {
            val share = (value - range.first).toFloat() / (range.last - range.first)
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 6.dp)
                    .background(colors.border, CircleShape),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(share)
                        .heightIn(min = 6.dp)
                        .background(colors.accentLink, CircleShape),
                )
            }
        },
        modifier = Modifier.semantics { contentDescription = description },
    )
}
