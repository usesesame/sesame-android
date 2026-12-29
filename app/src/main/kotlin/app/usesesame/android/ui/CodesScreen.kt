package app.usesesame.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.ItemKind

@Composable
fun CodesScreen(
    content: CodesContent,
    notice: String?,
    onCopy: (CodeRow) -> Unit,
) {
    val filter = rememberFilterState()
    val toasts = rememberToasts()
    TabScreen(
        header = { PageHeader(Copy.CODES, display = true) },
        toast = { NoticeToast(notice, toasts) },
    ) {
        Column(Modifier.fillMaxSize()) {
            val rows = (content as? CodesContent.Loaded)?.rows.orEmpty()
            if (rows.isNotEmpty()) {
                SearchField(filter, Copy.SEARCH_CODES, MAX_QUERY_LENGTH)
                Spacer(Modifier.height(Spacing.s3))
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(Spacing.s2),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Spacing.s5),
            ) {
                when (content) {
                    CodesContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                    is CodesContent.Failed -> ErrorText(Copy.errorMessage(content.kind))
                    is CodesContent.Loaded -> {
                        val shown = filterCodeRows(rows, filter.text.toString())
                        when {
                            rows.isEmpty() -> BodyText(Copy.NO_CODES)
                            shown.isEmpty() -> BodyText(Copy.NO_CODE_MATCHES)
                            else -> shown.forEach { row ->
                                key(row.id) {
                                    CodeCard(row) {
                                        toasts.again()
                                        onCopy(row)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodeCard(row: CodeRow, onCopy: () -> Unit) {
    val (copied, copy) = rememberCopied(onCopy)
    val current = row.current
    Card(
        padding = 0.dp,
        modifier = Modifier.clickable(
            interactionSource = null,
            indication = PressFeel(0.985f, SesameTheme.colors.fieldRing, radius = Radii.card),
            enabled = current != null,
            onClickLabel = Copy.copyAction(row.title),
            onClick = copy,
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.s4, vertical = Spacing.s3),
        ) {
            ItemAvatar(row.title, ItemKind.Login)
            Column(Modifier.weight(1f)) {
                CodeName(row)
                if (current == null) {
                    MetaText(Copy.CODE_UNAVAILABLE)
                } else {
                    CodeDigits(current)
                }
            }
            if (current != null) {
                CopyGlyph(copied)
                Countdown(current.secondsLeft, current.period, Modifier.padding(start = Spacing.s2))
            }
        }
    }
}

@Composable
private fun CodeName(row: CodeRow) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s2), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(
            text = row.title,
            style = MaterialTheme.typography.labelLarge,
            color = SesameTheme.colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (row.subtitle.isNotEmpty()) {
            Text(
                text = row.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = SesameTheme.colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun CodeDigits(code: CurrentCode, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.headlineSmall.copy(
        fontFamily = SesameFonts.code,
        fontWeight = FontWeight(Weights.MEDIUM),
    )
    key(code.code) {
        Text(
            text = formatCode(code.code),
            style = style,
            color = if (code.secondsLeft <= LOW_SECONDS) SesameTheme.colors.warn else SesameTheme.colors.text,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize),
            modifier = modifier.codeIn(),
        )
    }
}
