package app.usesesame.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.usesesame.android.R
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val DoorWidth = 372.dp
private val DoorFoot = 30.dp
private val StepInsets = listOf(46.dp, 102.dp, 170.dp, 252.dp)
private val LowWindow = 480.dp

@Composable
fun DoorScreen(title: String, turning: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val colors = SesameTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().background(colors.hall)) {
        val low = maxHeight < LowWindow
        val door = LocalDoor.current
        val closing = remember { door?.closing == true }
        val rise = rememberEntrance(DOOR_IN_MS, settled = closing)
        val spread = rememberEntrance(STEPS_IN_MS, settled = closing)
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
                    .onGloballyPositioned { place ->
                        door?.stands(Rect(place.positionInRoot(), place.size.toSize()), low)
                    }
                    .graphicsLayer { translationY = (1f - Motion.Glide.transform(rise.value)) * 20.dp.toPx() }
                    .drawBehind {
                        val bounds = Rect(Offset.Zero, size)
                        scale(0.94f + 0.06f * Motion.Glide.transform(spread.value)) {
                            drawSteps(colors.steps, bounds, low)
                        }
                        drawPath(doorway(bounds, 0f, low), colors.surface)
                    }
                    .padding(horizontal = 26.dp)
                    .padding(top = if (low) Spacing.s5 else 42.dp, bottom = 26.dp),
            ) {
                if (!low) DoorKey(turning)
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

private fun DrawScope.drawSteps(steps: List<Color>, bounds: Rect, low: Boolean) {
    steps.indices.reversed().forEach { drawPath(doorway(bounds, StepInsets[it].toPx(), low), steps[it]) }
}

private fun Density.doorway(bounds: Rect, spread: Float, low: Boolean): Path {
    val foot = CornerRadius(DoorFoot.toPx() + spread)
    val arch = if (low) foot else CornerRadius(bounds.width / 2 + spread)
    return Path().apply { addRoundRect(RoundRect(bounds.inflate(spread), arch, arch, foot, foot)) }
}

@Composable
private fun DoorKey(turning: Boolean) {
    val colors = SesameTheme.colors
    val turn by animateFloatAsState(
        targetValue = if (turning) 90f else 0f,
        animationSpec = tween(KEY_TURN_MS, easing = Motion.EaseOut),
        label = "key",
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(66.dp).background(colors.gold, CircleShape),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_keyhole),
            contentDescription = null,
            tint = colors.goldInk,
            modifier = Modifier.size(width = 21.dp, height = 30.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

private const val DOOR_IN_MS = 600
private const val STEPS_IN_MS = 800
private const val KEY_TURN_MS = 500
private const val OPEN_MS = 600
private const val CLOSE_MS = 820
private const val SHUT_AT = 0.74f

private enum class DoorMove { Open, Close }

class DoorState {
    private var bounds by mutableStateOf<Rect?>(null)
    private var low by mutableStateOf(false)
    private var move by mutableStateOf<DoorMove?>(null)
    private var room by mutableStateOf<Rect?>(null)
    private var clearing by mutableStateOf(false)

    val closing: Boolean get() = move == DoorMove.Close

    internal fun furnish(sheet: Rect) {
        if (!closing) room = sheet
    }

    suspend fun clearRoom() {
        val pace = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
        clearing = true
        try {
            delay((Motion.FAST * pace.coerceAtMost(1f)).toLong())
        } finally {
            clearing = false
        }
    }

    suspend fun awaitShut() {
        snapshotFlow { closing }.first { !it }
    }

    internal fun stands(at: Rect, lowWindow: Boolean) {
        bounds = at
        low = lowWindow
    }

    fun open() {
        move = DoorMove.Open
    }

    fun close() {
        move = DoorMove.Close
    }

    @Composable
    internal fun Room(content: @Composable () -> Unit) {
        val shown = animateFloatAsState(
            targetValue = if (clearing) 0f else 1f,
            animationSpec = if (clearing) tween(Motion.FAST) else snap(),
            label = "room",
        )
        if (clearing) EmptyRoom(room)
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown.value }) { content() }
    }

    @Composable
    internal fun Overlay() {
        val moving = move ?: return
        key(moving) {
            val progress = remember { Animatable(0f) }
            LaunchedEffect(progress) {
                val duration = if (moving == DoorMove.Open) OPEN_MS else CLOSE_MS
                progress.animateTo(1f, tween(duration, easing = LinearEasing))
                if (move == moving) move = null
            }
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    alpha = if (moving == DoorMove.Open) 1f else 1f - Motion.EaseOut.transform(((progress.value - SHUT_AT) / (1f - SHUT_AT)).coerceIn(0f, 1f))
                },
            ) {
                if (moving == DoorMove.Close) EmptyRoom(room)
                DoorWall { wall, opening -> doorScale(moving == DoorMove.Open, progress.value, wideOpen(wall, opening)) }
            }
        }
    }

    @Composable
    private fun DoorWall(growth: (wall: Size, opening: Size) -> Float) {
        val colors = SesameTheme.colors
        Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            drawRect(colors.hall)
            val opening = bounds ?: return@Canvas
            scale(growth(size, opening.size), opening.center) {
                drawSteps(colors.steps, opening, low)
                drawPath(doorway(opening, 0f, low), Color.Black, blendMode = BlendMode.Clear)
            }
        }
    }
}

fun CoroutineScope.lockBehind(door: DoorState?, lock: () -> Unit) {
    launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            door?.clearRoom()
        } finally {
            lock()
        }
    }
}

internal fun wideOpen(wall: Size, opening: Size): Float =
    if (opening.minDimension <= 0f) 1f else (1.3f * wall.maxDimension / opening.minDimension).coerceAtLeast(1f)

internal fun doorScale(opening: Boolean, progress: Float, wideOpen: Float): Float = if (opening) {
    1f + 6f * Motion.DoorOpen.transform(progress)
} else {
    wideOpen.pow(1f - Motion.DoorClose.transform((progress / SHUT_AT).coerceAtMost(1f)))
}

@Composable
private fun EmptyRoom(sheet: Rect?) {
    val colors = SesameTheme.colors
    Canvas(Modifier.fillMaxSize()) {
        drawRect(colors.frame)
        if (sheet != null) drawRoundRect(colors.sheet, sheet.topLeft, sheet.size, CornerRadius(Radii.sheet.toPx()))
    }
}

val LocalDoor = staticCompositionLocalOf<DoorState?> { null }

@Composable
fun DoorFrame(content: @Composable () -> Unit) {
    val door = remember { DoorState() }
    CompositionLocalProvider(LocalDoor provides door) {
        Box(Modifier.fillMaxSize()) {
            door.Room(content)
            door.Overlay()
        }
    }
}
