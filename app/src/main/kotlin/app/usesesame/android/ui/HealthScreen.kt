package app.usesesame.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthItem

@Composable
fun HealthScreen(content: HealthContent, onOpenItem: (HealthItem) -> Unit) {
    TabScreen(header = { PageHeader(HealthCopy.TITLE, display = true) }) {
        when (content) {
            HealthContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
            is HealthContent.Failed -> ErrorText(
                Copy.errorMessage(content.kind),
                Modifier.padding(vertical = Spacing.s4),
            )
            is HealthContent.Loaded -> HealthList(content, onOpenItem)
        }
    }
}

@Composable
private fun HealthList(content: HealthContent.Loaded, onOpenItem: (HealthItem) -> Unit) {
    val layout = content.layout
    val report = content.report
    val affected = report.loginCount - report.cleanCount
    var chosenKind by rememberSaveable { mutableStateOf<FindingKind?>(null) }
    var passedOpen by rememberSaveable { mutableStateOf(false) }
    val chosen = layout.shown(chosenKind)
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.s5)) {
        item(key = "summary") {
            Verdict(
                title = HealthCopy.verdict(affected, report.loginCount, layout.kinds.isNotEmpty()),
                detail = if (report.loginCount == 0) null else HealthCopy.checked(report.loginCount),
                marked = if (report.loginCount == 0) null else marksNeedingCare(affected, report.loginCount),
            ) {
                layout.first(chosen)?.let { first ->
                    Key({ onOpenItem(first) }, goldKey(), Modifier.padding(top = Spacing.s4)) { ink ->
                        KeyLabel(HealthCopy.START, ink)
                    }
                }
            }
        }
        if (layout.kinds.size > 1) {
            item(key = "kinds") {
                KindChoice(layout, chosen, Modifier.padding(top = Spacing.s5)) { chosenKind = it }
            }
        }
        layout.sections(chosen).forEach { section ->
            item(key = "section-${section.title}") { SectionHeader(section) }
            section.sets.forEachIndexed { index, set ->
                if (set.heading != null) {
                    item(key = "set-${section.title}-$index") {
                        CardSlice(first = index == 0, last = false) { SetHeading(set.heading) }
                    }
                }
                itemsIndexed(
                    items = set.items,
                    key = { _, item -> "row-${section.title}-${item.id}" },
                ) { place, item ->
                    CardSlice(
                        first = index == 0 && place == 0 && set.heading == null,
                        last = index == section.sets.lastIndex && place == set.items.lastIndex,
                    ) {
                        if (place > 0) HorizontalDivider(color = SesameTheme.colors.borderSoft)
                        FindingRow(item, HealthCopy.reasons(item.kinds, chosen)) { onOpenItem(item) }
                    }
                }
            }
        }
        if (layout.passed.isNotEmpty()) {
            item(key = "passed") {
                Card(Modifier.padding(top = Spacing.s5)) {
                    PassedHeader(layout.passed.size, passedOpen) { passedOpen = !passedOpen }
                    AnimatedVisibility(
                        visible = passedOpen,
                        enter = expandVertically(tween(REVEAL_MS, easing = Motion.Glide)) + fadeIn(tween(Motion.MID)),
                        exit = shrinkVertically(tween(REVEAL_MS, easing = Motion.Glide)) + fadeOut(tween(Motion.FAST)),
                    ) {
                        Column { layout.passed.forEach { PassedRow(it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun KindChoice(
    layout: HealthLayout,
    chosen: FindingKind?,
    modifier: Modifier = Modifier,
    onChoose: (FindingKind?) -> Unit,
) {
    val colors = SesameTheme.colors
    val spots = remember { mutableStateMapOf<FindingKind?, Rect>() }
    val spot = spots[chosen]
    val marker by animateRectAsState(
        targetValue = spot ?: Rect.Zero,
        animationSpec = if (spot == null) snap() else tween(Motion.MARKER, easing = Motion.Glide),
        label = "kind",
    )
    val everything: List<FindingKind?> = if (layout.everything.isEmpty()) emptyList() else listOf(null)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
        verticalArrangement = Arrangement.spacedBy(Spacing.s1),
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (spot != null) {
                    drawRoundRect(colors.key, marker.topLeft, marker.size, CornerRadius(Radii.key.toPx()))
                }
            }
            .selectableGroup()
            .semantics { contentDescription = HealthCopy.KINDS },
    ) {
        (everything + layout.kinds.keys).forEach { kind ->
            KindKey(
                label = if (kind == null) HealthCopy.EVERYTHING else HealthCopy.short(kind),
                count = if (kind == null) layout.everything.size else layout.kinds.getValue(kind).size,
                selected = kind == chosen,
                modifier = Modifier.onPlaced { spots[kind] = it.boundsInParent() },
            ) { onChoose(kind) }
        }
    }
}

@Composable
private fun KindKey(label: String, count: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
        modifier = modifier
            .selectable(
                selected = selected,
                interactionSource = null,
                indication = PressFeel(0.96f, colors.fieldRing),
                role = Role.RadioButton,
                onClick = onClick,
            )
            .heightIn(min = 40.dp)
            .padding(horizontal = Spacing.s3),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight(Weights.BOLD)),
            color = if (selected) colors.text else colors.textSoft,
            modifier = Modifier.weight(1f, fill = false),
        )
        MetaText(count.toString())
    }
}

private const val REVEAL_MS = 420

@Composable
private fun CardSlice(first: Boolean, last: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = SesameTheme.colors
    val top = if (first) Radii.card else 0.dp
    val foot = if (last) Radii.card else 0.dp
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(top, top, foot, foot))
            .background(colors.surface)
            .drawBehind {
                val line = 1.dp.toPx()
                val hidden = Radii.card.toPx() * 2
                val above = if (first) 0f else hidden
                val below = if (last) 0f else hidden
                drawRoundRect(
                    color = colors.cardEdge,
                    topLeft = Offset(line / 2, line / 2 - above),
                    size = Size(size.width - line, size.height - line + above + below),
                    cornerRadius = CornerRadius(Radii.card.toPx()),
                    style = Stroke(line),
                )
            }
            .padding(horizontal = Spacing.s4),
        content = content,
    )
}

@Composable
private fun SectionHeader(section: HealthSection) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.s5, bottom = Spacing.s3)
            .semantics(mergeDescendants = true) { heading() },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
            Text(
                text = section.title,
                style = MaterialTheme.typography.titleMedium,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            )
            MetaText(section.count.toString(), Modifier.alignByBaseline())
        }
        if (section.hint != null) MetaText(section.hint, Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SetHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = SesameTheme.colors.textMuted,
        modifier = Modifier.padding(top = Spacing.s3),
    )
}

@Composable
private fun FindingRow(item: HealthItem, reasons: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(vertical = Spacing.s3),
    ) {
        ItemAvatar(item.title, item.itemKind)
        Column(Modifier.weight(1f)) {
            ItemTitle(item.title, item.subtitle)
            if (reasons != null) {
                Text(
                    text = reasons,
                    style = MaterialTheme.typography.bodySmall,
                    color = SesameTheme.colors.textSoft,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun PassedHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(REVEAL_MS, easing = Motion.Glide),
        label = "passed",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .heightIn(min = 60.dp)
            .padding(vertical = Spacing.s2)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
    ) {
        Text(
            text = HealthCopy.passed(count),
            style = MaterialTheme.typography.titleSmall,
            color = SesameTheme.colors.text,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_down),
            contentDescription = null,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

@Composable
private fun PassedRow(kind: FindingKind) {
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    MetaText(HealthCopy.passedText(kind), Modifier.padding(vertical = Spacing.s3))
}
