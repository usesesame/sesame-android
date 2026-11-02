package app.usesesame.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.VaultErrorKind

@Composable
fun HealthScreen(
    content: HealthContent,
    onBack: () -> Unit,
    onOpenItem: (HealthItem) -> Unit,
) {
    TabFrame {
        TextAction(Copy.BACK, onBack)
        ScreenTitle(HealthCopy.TITLE)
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
    var clearOpen by rememberSaveable { mutableStateOf(false) }
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        item(key = "summary") {
            MetaText(
                HealthCopy.summary(content.report.cleanCount, content.report.loginCount),
                Modifier.padding(top = Spacing.s1, bottom = Spacing.s2),
            )
        }
        layout.sections.forEach { section ->
            item(key = "section-${section.kind}") { SectionHeader(section) }
            section.groups.forEachIndexed { index, group ->
                if (group.heading != null) {
                    item(key = "group-${section.kind}-$index") {
                        MetaText(group.heading, Modifier.padding(top = Spacing.s3))
                    }
                }
                items(items = group.items, key = { "row-${section.kind}-${it.id}" }) { item ->
                    HealthRow(item, onClick = { onOpenItem(item) })
                }
            }
        }
        if (layout.clear.isNotEmpty()) {
            item(key = "clear-header") {
                ClearHeader(layout.clear.size, clearOpen) { clearOpen = !clearOpen }
            }
            if (clearOpen) {
                items(items = layout.clear, key = { "clear-${it}" }) { kind -> ClearRow(kind) }
            }
        }
    }
}

@Composable
private fun SectionHeader(section: HealthSection) {
    val colors = SesameTheme.colors
    Column(modifier = Modifier.padding(top = Spacing.s4)) {
        Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    contentDescription = HealthCopy.sectionDescription(section.kind, section.count)
                },
        ) {
            Column(modifier = Modifier.weight(1f)) {
                SectionLabel(HealthCopy.categoryTitle(section.kind))
                MetaText(HealthCopy.activeText(section.kind), Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(Spacing.s3))
            Text(
                text = section.count.toString(),
                style = MaterialTheme.typography.titleSmall,
                color = colors.textHeading,
            )
        }
        Spacer(Modifier.height(Spacing.s1))
        HorizontalDivider(color = colors.borderSoft)
    }
}

@Composable
private fun HealthRow(item: HealthItem, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotEmpty()) MetaText(item.subtitle, Modifier.padding(top = 2.dp))
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        HorizontalDivider(color = colors.borderSoft)
    }
}

@Composable
private fun ClearHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val colors = SesameTheme.colors
    Column(modifier = Modifier.padding(top = Spacing.s4)) {
        HorizontalDivider(color = colors.borderSoft)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onToggle)
                .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier
                    .size(20.dp)
                    .rotate(if (open) 90f else 0f),
            )
            Spacer(Modifier.width(Spacing.s2))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = HealthCopy.NO_ISSUES,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textMuted,
                )
                MetaText(HealthCopy.clearCount(count))
            }
        }
    }
}

@Composable
private fun ClearRow(kind: FindingKind) {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.s5, top = Spacing.s2, bottom = Spacing.s2),
    ) {
        Text(
            text = HealthCopy.categoryTitle(kind),
            style = MaterialTheme.typography.bodyMedium,
            color = SesameTheme.colors.textMuted,
        )
        MetaText(HealthCopy.clearText(kind))
    }
}
