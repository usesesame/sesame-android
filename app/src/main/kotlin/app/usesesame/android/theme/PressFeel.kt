package app.usesesame.android.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

data class PressFeel(
    private val shrink: Float,
    private val ring: Color,
    private val wash: Color = Color.Transparent,
    private val radius: Dp = Radii.key,
    private val reach: Dp = 0.dp,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        PressFeelNode(interactionSource, shrink, ring, wash, radius, reach)
}

private class PressFeelNode(
    private val source: InteractionSource,
    private val shrink: Float,
    private val ring: Color,
    private val wash: Color,
    private val radius: Dp,
    private val reach: Dp,
) : Modifier.Node(), DrawModifierNode {
    private val pressed = Animatable(0f)
    private var focused = false

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collectLatest { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> pressed.animateTo(1f, tween(Motion.PRESS))
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        pressed.animateTo(1f, tween(Motion.PRESS))
                        pressed.animateTo(0f, tween(Motion.MID, easing = Motion.EaseOut))
                    }
                    is FocusInteraction.Focus -> showFocus(true)
                    is FocusInteraction.Unfocus -> showFocus(false)
                }
            }
        }
    }

    private fun showFocus(shown: Boolean) {
        focused = shown
        invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val spread = reach.toPx()
        val corner = CornerRadius(radius.toPx())
        val start = Offset(-spread, 0f)
        val area = Size(size.width + 2 * spread, size.height)
        scale(1f - (1f - shrink) * pressed.value) {
            if (pressed.value > 0f) {
                drawRoundRect(wash.copy(alpha = wash.alpha * pressed.value), start, area, corner)
            }
            this@draw.drawContent()
        }
        if (focused) drawRoundRect(ring, start, area, corner, Stroke(2.dp.toPx()))
    }
}
