package app.usesesame.android.ui

import android.provider.Settings
import androidx.compose.foundation.layout.WindowInsets
import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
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
import kotlinx.coroutines.flow.drop

enum class Destination(val label: String, val icon: Int) {
    Vault(Copy.VAULT, R.drawable.ic_vault),
    Codes(Copy.CODES, R.drawable.ic_codes),
    Security(HealthCopy.TITLE, R.drawable.ic_security),
    Generator(Copy.GENERATOR, R.drawable.ic_generator),
    Backups(BackupCopy.TITLE, R.drawable.ic_backups),
    Trash(Copy.TRASH, R.drawable.ic_trash),
    Settings(Copy.SETTINGS, R.drawable.ic_settings),
}

internal val rootTabs = Destination.entries.take(4)
internal val morePages = Destination.entries.drop(4)

internal fun tabPlace(destination: Destination): Int = destination.ordinal.coerceAtMost(rootTabs.size)

class RootNav(start: Destination, val onOpenSync: () -> Unit, val onLock: () -> Unit) {
    internal val place = Animatable(tabPlace(start).toFloat())
}

val LocalRootNav = compositionLocalOf<RootNav?> { null }

private val RAIL_WIDE_WIDTH = 840.dp
private val RAIL_MIN_WIDTH = 600.dp
private const val BAR_LABEL_MAX_SCALE = 1.3f

@Composable
fun MainFrame(
    destination: Destination,
    onSelect: (Destination) -> Unit,
    content: @Composable () -> Unit,
) {
    val nav = LocalRootNav.current ?: remember { RootNav(destination, {}, {}) }
    val place = tabPlace(destination)
    LaunchedEffect(nav, place) {
        nav.place.animateTo(place.toFloat(), tween(Motion.MARKER, easing = Motion.Glide))
    }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(Modifier.fillMaxSize().background(SesameTheme.colors.frame)) {
        val rail = maxWidth >= RAIL_WIDE_WIDTH || (maxWidth >= RAIL_MIN_WIDTH && maxWidth > maxHeight)
        if (rail) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                    .padding(end = SheetMargin, bottom = SheetMargin),
            ) {
                RootRail(destination, nav, onSelect)
                Box(Modifier.weight(1f).fillMaxHeight().sheet()) { content() }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom))
                        .padding(horizontal = SheetMargin)
                        .padding(bottom = if (keyboardOpen) SheetMargin else 0.dp)
                        .sheet(),
                ) {
                    content()
                }
                if (!keyboardOpen) RootBar(destination, nav, onSelect)
            }
        }
    }
}

@Composable
private fun RootBar(destination: Destination, nav: RootNav, onSelect: (Destination) -> Unit) {
    val key = SesameTheme.colors.frameKey
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(SheetMargin)
            .drawBehind {
                val width = size.width / (rootTabs.size + 1)
                val start = width * nav.place.value
                val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - width
                drawRoundRect(key, Offset(left, 0f), Size(width, size.height), CornerRadius(Radii.key.toPx()))
            }
            .selectableGroup(),
    ) {
        rootTabs.forEach { entry ->
            RootBarItem(entry.label, entry.icon, entry == destination, { onSelect(entry) }, Modifier.weight(1f))
        }
        Box(Modifier.weight(1f)) {
            var open by remember { mutableStateOf(false) }
            RootBarItem(Copy.MORE, R.drawable.ic_dots, destination in morePages, { open = true })
            Menu(open, MenuPlace.AboveEnd, onDismiss = { open = false }, width = 220.dp) {
                MoreRows(destination, nav, onSelect) { open = false }
            }
        }
    }
}

@Composable
private fun rootFeel() = PressFeel(0.97f, SesameTheme.colors.frameMark)

@Composable
private fun RootBarItem(
    label: String,
    @DrawableRes icon: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s1, Alignment.CenterVertically),
        modifier = modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = rootFeel(),
                role = Role.Tab,
                onClick = onClick,
            )
            .heightIn(min = 56.dp)
            .padding(vertical = Spacing.s1),
    ) {
        RootIcon(icon, selected)
        val density = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(BAR_LABEL_MAX_SCALE)),
        ) {
            RootLabel(label, selected, MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
internal fun MoreRows(
    destination: Destination,
    nav: RootNav,
    onSelect: (Destination) -> Unit,
    onDone: () -> Unit,
) {
    morePages.forEach { page ->
        if (page == Destination.Trash) {
            MenuRow(SyncCopy.SETTINGS_ENTRY, { onDone(); nav.onOpenSync() }, R.drawable.ic_refresh)
        }
        MenuRow(page.label, { onDone(); onSelect(page) }, page.icon, chosen = page == destination)
    }
    MenuDivider()
    MenuRow(Copy.LOCK, { onDone(); nav.onLock() }, R.drawable.ic_lock)
}

@Composable
private fun RootIcon(@DrawableRes icon: Int, selected: Boolean) {
    val colors = SesameTheme.colors
    val tint by animateColorAsState(
        targetValue = if (selected) colors.frameMark else colors.frameInkMuted,
        animationSpec = tween(Motion.FAST),
        label = "icon",
    )
    Icon(painterResource(icon), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
}

@Composable
private fun RootLabel(label: String, selected: Boolean, style: TextStyle) {
    val colors = SesameTheme.colors
    Text(
        text = label,
        style = style.copy(fontWeight = FontWeight(if (selected) Weights.BOLD else Weights.MEDIUM)),
        color = if (selected) colors.frameInk else colors.frameInkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RootRail(destination: Destination, nav: RootNav, onSelect: (Destination) -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val width = when {
        fontScale >= 2f -> 208.dp
        fontScale >= 1.5f -> 176.dp
        else -> 160.dp
    }
    val key = SesameTheme.colors.frameKey
    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.s2),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(Spacing.s1),
            modifier = Modifier.drawBehind {
                val gap = Spacing.s1.toPx()
                val height = (size.height - gap * rootTabs.size) / (rootTabs.size + 1)
                val top = (height + gap) * nav.place.value
                drawRoundRect(key, Offset(0f, top), Size(size.width, height), CornerRadius(Radii.key.toPx()))
            }.selectableGroup(),
        ) {
            rootTabs.forEach { entry ->
                RootRailItem(entry.label, entry.icon, entry == destination) { onSelect(entry) }
            }
            Box {
                var open by remember { mutableStateOf(false) }
                RootRailItem(Copy.MORE, R.drawable.ic_dots, destination in morePages) { open = true }
                Menu(open, MenuPlace.BelowStart, onDismiss = { open = false }, width = 220.dp) {
                    MoreRows(destination, nav, onSelect) { open = false }
                }
            }
        }
    }
}

@Composable
private fun RootRailItem(label: String, @DrawableRes icon: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
        modifier = Modifier
            .fillMaxWidth()
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = rootFeel(),
                role = Role.Tab,
                onClick = onClick,
            )
            .heightIn(min = ControlSize.lg)
            .padding(horizontal = Spacing.s3, vertical = Spacing.s2),
    ) {
        RootIcon(icon, selected)
        RootLabel(label, selected, MaterialTheme.typography.labelLarge)
    }
}
