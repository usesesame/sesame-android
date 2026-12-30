package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing

internal enum class MenuPlace { BelowStart, BelowEnd, AboveEnd }

@Composable
internal fun Menu(
    open: Boolean,
    place: MenuPlace,
    onDismiss: () -> Unit,
    width: Dp = 248.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!open) return
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(place, gap) { MenuPosition(place, gap) }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        MenuSurface(rises = place == MenuPlace.AboveEnd, width = width, content = content)
    }
}

private class MenuPosition(private val place: MenuPlace, private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val atLeft = (place == MenuPlace.BelowStart) == (layoutDirection == LayoutDirection.Ltr)
        val x = if (atLeft) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val y = if (place == MenuPlace.AboveEnd) {
            anchorBounds.top - gap - popupContentSize.height
        } else {
            anchorBounds.bottom + gap
        }
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            y.coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
    }
}

@Composable
internal fun MenuSurface(
    rises: Boolean,
    width: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = SesameTheme.colors
    val shape = RoundedCornerShape(Radii.menu)
    val progress = rememberEntrance(Motion.MENU)
    Column(
        modifier = modifier
            .graphicsLayer {
                val shown = progress.value
                alpha = Motion.Glide.transform((shown / 0.3f).coerceAtMost(1f))
                translationY = (1f - Motion.Glide.transform(shown)) * (if (rises) 10.dp else (-6).dp).toPx()
            }
            .widthIn(max = width)
            .fillMaxWidth()
            .heightIn(max = 640.dp)
            .shadow(16.dp, shape)
            .background(colors.surfaceRaised, shape)
            .border(1.dp, colors.border, shape)
            .verticalScroll(rememberScrollState())
            .padding(6.dp),
        content = content,
    )
}

@Composable
internal fun MenuRow(
    label: String,
    onClick: () -> Unit,
    @DrawableRes icon: Int? = null,
    chosen: Boolean? = null,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = SesameTheme.colors
    val ink = when {
        !enabled -> colors.offInk
        destructive -> colors.danger
        else -> colors.text
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = null,
                indication = PressFeel(0.985f, colors.fieldRing, colors.wash),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .then(if (chosen == null) Modifier else Modifier.semantics { selected = chosen })
            .heightIn(min = ControlSize.lg)
            .padding(horizontal = Spacing.s3, vertical = 6.dp),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = when {
                    destructive || !enabled -> ink
                    chosen == true -> colors.accentLink
                    else -> colors.textMuted
                },
                modifier = Modifier.size(18.dp),
            )
        }
        Text(
            text = label,
            style = if (chosen == true) MaterialTheme.typography.labelLarge else MaterialTheme.typography.titleSmall,
            color = ink,
            modifier = Modifier.weight(1f),
        )
        if (chosen == true) CheckMark(checked = true, round = true)
    }
}

@Composable
internal fun MenuDivider() {
    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = SesameTheme.colors.borderSoft)
}
