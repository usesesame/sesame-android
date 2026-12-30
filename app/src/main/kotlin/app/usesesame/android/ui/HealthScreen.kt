package app.usesesame.android.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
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
    var clearOpen by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = Spacing.s5)) {
        item(key = "summary") {
            Verdict(
                title = HealthCopy.verdict(report.cleanCount, report.loginCount),
                detail = if (report.loginCount == 0) null else HealthCopy.summary(report.cleanCount, report.loginCount),
                marked = if (report.loginCount == 0) {
                    null
                } else {
                    marksNeedingCare(report.loginCount - report.cleanCount, report.loginCount)
                },
            ) {
                val first = layout.sections.firstOrNull()?.groups?.firstOrNull()?.items?.firstOrNull()
                if (first != null) {
                    Key({ onOpenItem(first) }, goldKey(), Modifier.padding(top = Spacing.s4)) { ink ->
                        KeyLabel(HealthCopy.START, ink)
                    }
                }
            }
        }
        layout.sections.forEach { section ->
            item(key = "section-${section.kind}") { SectionHeader(section) }
            val last = section.groups.lastIndex
            section.groups.forEachIndexed { index, group ->
                if (group.heading != null) {
                    item(key = "group-${section.kind}-$index") {
                        CardSlice(first = index == 0, last = false) { GroupHeading(group.heading) }
                    }
                }
                itemsIndexed(
                    items = group.items,
                    key = { _, item -> "row-${section.kind}-${item.id}" },
                ) { row, item ->
                    CardSlice(
                        first = index == 0 && row == 0 && group.heading == null,
                        last = index == last && row == group.items.lastIndex,
                    ) {
                        if (row > 0) HorizontalDivider(color = SesameTheme.colors.borderSoft)
                        HealthRow(item) { onOpenItem(item) }
                    }
                }
            }
        }
        if (layout.clear.isNotEmpty()) {
            item(key = "clear") {
                Card(Modifier.padding(top = Spacing.s5)) {
                    ClearHeader(layout.clear.size, clearOpen) { clearOpen = !clearOpen }
                    AnimatedVisibility(
                        visible = clearOpen,
                        enter = expandVertically(tween(REVEAL_MS, easing = Motion.Glide)) + fadeIn(tween(Motion.MID)),
                        exit = shrinkVertically(tween(REVEAL_MS, easing = Motion.Glide)) + fadeOut(tween(Motion.FAST)),
                    ) {
                        Column { layout.clear.forEach { ClearRow(it) } }
                    }
                }
            }
        }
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
            .semantics(mergeDescendants = true) {
                contentDescription = HealthCopy.sectionDescription(section.kind, section.count)
                heading()
            },
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
            Text(
                text = HealthCopy.categoryTitle(section.kind),
                style = MaterialTheme.typography.titleMedium,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
            )
            MetaText(section.count.toString(), Modifier.alignByBaseline())
        }
        MetaText(HealthCopy.activeText(section.kind), Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun GroupHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = SesameTheme.colors.textMuted,
        modifier = Modifier.padding(top = Spacing.s3),
    )
}

@Composable
private fun HealthRow(item: HealthItem, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(vertical = Spacing.s2),
    ) {
        ItemAvatar(item.title, item.itemKind)
        ItemTitle(item.title, item.subtitle, Modifier.weight(1f))
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun ClearHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(REVEAL_MS, easing = Motion.Glide),
        label = "clear",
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
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = HealthCopy.NO_ISSUES,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
            )
            MetaText(HealthCopy.clearCount(count))
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_down),
            contentDescription = null,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = turn },
        )
    }
}

@Composable
private fun ClearRow(kind: FindingKind) {
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
        Text(
            text = HealthCopy.categoryTitle(kind),
            style = MaterialTheme.typography.titleSmall,
            color = SesameTheme.colors.text,
        )
        MetaText(HealthCopy.clearText(kind))
    }
}
