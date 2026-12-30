package app.usesesame.android.theme

import androidx.compose.animation.core.CubicBezierEasing

object Motion {
    const val PRESS = 80
    const val FAST = 140
    const val MID = 220
    const val LEAVE = 240
    const val MENU = 300
    const val MARKER = 340
    const val TICK = 360
    const val ENTER = 540

    val EaseOut = CubicBezierEasing(0.2f, 0.8f, 0.2f, 1f)
    val Glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val Leave = CubicBezierEasing(0.5f, 0f, 0.9f, 0.4f)
    val DoorOpen = CubicBezierEasing(0.6f, 0.02f, 0.3f, 1f)
    val DoorClose = CubicBezierEasing(0.35f, 0f, 0.15f, 1f)
}
