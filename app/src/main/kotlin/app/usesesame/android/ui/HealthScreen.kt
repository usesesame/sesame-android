package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.VaultErrorKind

private val CategoryIconSize = 24.dp
private val ContentIndent = CategoryIconSize + Spacing.s2

@DrawableRes
private fun FindingKind.icon(): Int = when (this) {
    FindingKind.Reused -> R.drawable.ic_health_link
    FindingKind.CompromisedPattern -> R.drawable.ic_health_warning
    FindingKind.Weak -> R.drawable.ic_health_strength
    FindingKind.Common -> R.drawable.ic_health_common
    FindingKind.Old -> R.drawable.ic_health_clock
    FindingKind.Duplicate -> R.drawable.ic_health_copy
    FindingKind.MissingWebsite -> R.drawable.ic_kind_login
    FindingKind.MissingTwoFactor -> R.drawable.ic_health_key
    FindingKind.MissingRecovery -> R.drawable.ic_health_recovery
    FindingKind.ExpiredCard, FindingKind.ExpiringCard -> R.drawable.ic_kind_card
    FindingKind.TwoFactorSite -> R.drawable.ic_codes
}

@Composable
fun HealthScreen(
    content: HealthContent,
    onBack: () -> Unit,
    onOpenItem: (HealthItem) -> Unit,
) {
    TabScreen(header = { PageHeader(HealthCopy.TITLE, onBack = onBack) }) {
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
    LazyColumn(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Spacing.s4)) {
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
                    item(key = "group-${section.kind}-$index") { GroupHeading(group.heading) }
                }
                itemsIndexed(
                    items = group.items,
                    key = { _, item -> "row-${section.kind}-${item.id}" },
                ) { rowIndex, item ->
                    HealthRow(
                        item = item,
                        showDivider = rowIndex < group.items.lastIndex,
                        onClick = { onOpenItem(item) },
                    )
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
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.s5)
            .semantics(mergeDescendants = true) {
                contentDescription = HealthCopy.sectionDescription(section.kind, section.count)
                heading()
            },
    ) {
        Icon(
            painter = painterResource(section.kind.icon()),
            contentDescription = null,
            tint = colors.textMuted,
            modifier = Modifier.size(CategoryIconSize),
        )
        Spacer(Modifier.width(Spacing.s2))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = HealthCopy.categoryTitle(section.kind),
                style = MaterialTheme.typography.titleMedium,
                color = colors.text,
            )
            MetaText(HealthCopy.activeText(section.kind), Modifier.padding(top = Spacing.s1))
        }
        Spacer(Modifier.width(Spacing.s3))
        Text(
            text = section.count.toString(),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun GroupHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = SesameTheme.colors.textMuted,
        modifier = Modifier.padding(start = ContentIndent, top = Spacing.s3),
    )
}

@Composable
private fun HealthRow(item: HealthItem, showDivider: Boolean, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ContentIndent),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ControlSize.lg)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s2),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text,
                )
                if (item.subtitle.isNotEmpty()) MetaText(item.subtitle, Modifier.padding(top = 2.dp))
            }
            Spacer(Modifier.width(Spacing.s3))
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
        }
        if (showDivider) HorizontalDivider(color = colors.borderSoft)
    }
}

@Composable
private fun ClearHeader(count: Int, open: Boolean, onToggle: () -> Unit) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.s5)
            .heightIn(min = ControlSize.lg)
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
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textMuted,
            )
            MetaText(HealthCopy.clearCount(count))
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
