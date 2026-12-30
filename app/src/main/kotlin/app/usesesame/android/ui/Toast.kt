package app.usesesame.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.AccessibilityManager
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import kotlinx.coroutines.delay

private const val TOAST_MS = 4000L

internal class Toasts {
    var shows by mutableIntStateOf(0)
        private set

    fun again() {
        shows += 1
    }
}

@Composable
internal fun rememberToasts(): Toasts = remember { Toasts() }

@Composable
internal fun NoticeToast(notice: String?, toasts: Toasts, modifier: Modifier = Modifier) {
    val access: AccessibilityManager? = LocalAccessibilityManager.current
    var shown by remember { mutableStateOf(false) }
    var words by remember { mutableStateOf("") }
    LaunchedEffect(notice, toasts.shows) {
        if (notice.isNullOrEmpty()) {
            shown = false
            return@LaunchedEffect
        }
        words = notice
        shown = true
        delay(access?.calculateRecommendedTimeoutMillis(TOAST_MS, containsIcons = true, containsText = true) ?: TOAST_MS)
        shown = false
    }
    AnimatedVisibility(
        visible = shown,
        enter = slideInVertically(tween(Motion.ENTER, easing = Motion.Glide)) { it * 2 },
        exit = slideOutVertically(tween(Motion.LEAVE, easing = Motion.Leave)) { it * 2 },
        modifier = modifier.padding(Spacing.s4),
    ) {
        val colors = SesameTheme.colors
        val shape = RoundedCornerShape(15.dp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            modifier = Modifier
                .widthIn(max = 480.dp)
                .shadow(8.dp, shape)
                .background(colors.toast, shape)
                .heightIn(min = 48.dp)
                .padding(start = 15.dp, top = Spacing.s2, end = 18.dp, bottom = Spacing.s2)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = colors.ok,
                modifier = Modifier.size(18.dp),
            )
            Text(words, style = MaterialTheme.typography.labelMedium, color = colors.text)
        }
    }
}
