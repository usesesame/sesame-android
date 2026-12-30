package app.usesesame.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.Motion

@Composable
internal fun rememberEntrance(duration: Int, vararg keys: Any?, settled: Boolean = false): Animatable<Float, *> {
    val progress = remember(*keys) { Animatable(if (settled) 1f else 0f) }
    LaunchedEffect(progress) { progress.animateTo(1f, tween(duration, easing = LinearEasing)) }
    return progress
}

@Composable
internal fun Modifier.glideIn(step: Int): Modifier {
    val progress = rememberEntrance(Motion.ENTER)
    return graphicsLayer {
        val shown = progress.value
        alpha = 0.3f + 0.7f * Motion.Glide.transform((shown / 0.2f).coerceAtMost(1f))
        translationY = (1f - Motion.Glide.transform(shown)) * step * 12.dp.toPx()
    }
}

@Composable
internal fun Modifier.shakeOn(key: Any?): Modifier {
    if (key == null) return this
    val progress = rememberEntrance(400, key)
    return graphicsLayer {
        val shown = progress.value
        translationX = when {
            shown < 0.35f -> -5f + 9f * shown / 0.35f
            shown < 0.7f -> 4f - 6f * (shown - 0.35f) / 0.35f
            else -> -2f + 2f * (shown - 0.7f) / 0.3f
        }.dp.toPx()
    }
}

@Composable
internal fun Modifier.tickIn(): Modifier {
    val progress = rememberEntrance(Motion.TICK)
    return graphicsLayer {
        val shown = Motion.Glide.transform(progress.value)
        scaleX = 0.4f + 0.6f * shown
        scaleY = scaleX
        rotationZ = (1f - shown) * -24f
    }
}

@Composable
internal fun Modifier.codeIn(): Modifier {
    val progress = rememberEntrance(Motion.TICK)
    return graphicsLayer {
        val shown = Motion.Glide.transform(progress.value)
        alpha = shown
        translationY = (1f - shown) * 7.dp.toPx()
    }
}

@Composable
internal fun Modifier.starIn(): Modifier {
    val progress = rememberEntrance(Motion.TICK)
    return graphicsLayer {
        val shown = Motion.Glide.transform(progress.value)
        scaleX = 0.5f + 0.5f * shown
        scaleY = scaleX
        rotationZ = (1f - shown) * -72f
    }
}
