package app.usesesame.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing

private val DoorWidth = 372.dp
private val DoorFoot = 30.dp
private val StepInsets = listOf(46.dp, 102.dp, 170.dp, 252.dp)
private val LowWindow = 480.dp

@Composable
fun DoorScreen(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = SesameTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.hall)) {
        val low = maxHeight < LowWindow
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                .padding(Spacing.s4),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .widthIn(max = DoorWidth)
                    .fillMaxWidth()
                    .drawBehind {
                        colors.steps.indices.reversed().forEach { drawDoor(colors.steps[it], StepInsets[it], low) }
                        drawDoor(colors.surface, 0.dp, low)
                    }
                    .padding(horizontal = 26.dp)
                    .padding(top = if (low) Spacing.s5 else 42.dp, bottom = 26.dp),
            ) {
                if (!low) DoorKey()
                Text(
                    text = title,
                    style = MaterialTheme.typography.displaySmall,
                    color = colors.text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .padding(top = if (low) 0.dp else Spacing.s5, bottom = Spacing.s3)
                        .semantics { heading() },
                )
                content()
            }
        }
    }
}

private fun DrawScope.drawDoor(color: Color, inset: Dp, low: Boolean) {
    val spread = inset.toPx()
    val foot = CornerRadius(DoorFoot.toPx() + spread)
    val arch = if (low) foot else CornerRadius(size.width / 2 + spread)
    val outline = Rect(-spread, -spread, size.width + spread, size.height + spread)
    drawPath(Path().apply { addRoundRect(RoundRect(outline, arch, arch, foot, foot)) }, color)
}

@Composable
private fun DoorKey() {
    val colors = SesameTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(66.dp).background(colors.gold, CircleShape),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_keyhole),
            contentDescription = null,
            tint = colors.goldInk,
            modifier = Modifier.size(width = 21.dp, height = 30.dp),
        )
    }
}
