package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

val kindFilterOrder: List<ItemKind> = listOf(
    ItemKind.Login,
    ItemKind.Card,
    ItemKind.SecureNote,
    ItemKind.Identity,
    ItemKind.WifiNetwork,
    ItemKind.SshKey,
    ItemKind.SoftwareLicense,
    ItemKind.Document,
    ItemKind.CustomRecord,
)

@DrawableRes
fun kindIcon(kind: ItemKind): Int = when (kind) {
    ItemKind.Login -> R.drawable.ic_kind_login
    ItemKind.Card -> R.drawable.ic_kind_card
    ItemKind.SecureNote -> R.drawable.ic_kind_secure_note
    ItemKind.Identity -> R.drawable.ic_kind_identity
    ItemKind.WifiNetwork -> R.drawable.ic_kind_wifi_network
    ItemKind.SshKey -> R.drawable.ic_kind_ssh_key
    ItemKind.SoftwareLicense -> R.drawable.ic_kind_software_license
    ItemKind.Document -> R.drawable.ic_kind_document
    ItemKind.CustomRecord -> R.drawable.ic_kind_custom_record
}

@Composable
fun SearchField(
    state: TextFieldState,
    label: String,
    maxLength: Int,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        state = state,
        lineLimits = TextFieldLineLimits.SingleLine,
        inputTransformation = InputTransformation.maxLength(maxLength),
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = SesameTheme.colors.text),
        cursorBrush = SolidColor(SesameTheme.colors.text),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
        decorator = { inner ->
            FieldBox(focused) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        tint = SesameTheme.colors.textMuted,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(Spacing.s2))
                    Box(modifier = Modifier.weight(1f)) {
                        if (state.text.isEmpty()) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = SesameTheme.colors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                }
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .outsideAutofill()
            .semantics { contentDescription = label }
            .onFocusChanged { focused = it.isFocused },
    )
}

@Composable
fun KindFilterRow(
    selected: ItemKind?,
    onSelect: (ItemKind?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .selectableGroup()
            .semantics { contentDescription = Copy.KIND_FILTER },
    ) {
        ChoiceChip(Copy.kindFilterLabel(null), selected == null) { onSelect(null) }
        kindFilterOrder.forEach { kind ->
            ChoiceChip(Copy.kindFilterLabel(kind), selected == kind) { onSelect(kind) }
        }
    }
}

@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    val shape = RoundedCornerShape(Radii.pill)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.textHeading else colors.textMuted,
            maxLines = 1,
            modifier = Modifier
                .background(if (selected) colors.chipBg else colors.bg, shape)
                .border(1.dp, if (selected) colors.accentLink else colors.border, shape)
                .padding(horizontal = Spacing.s3, vertical = Spacing.s2),
        )
    }
}

@Composable
fun ItemRow(
    item: ItemSummary,
    showKind: Boolean,
    showFavourite: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = SesameTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            if (showKind) {
                Icon(
                    painter = painterResource(kindIcon(item.kind)),
                    contentDescription = Copy.kindLabel(item.kind),
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(Spacing.s3))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotEmpty()) {
                    MetaText(item.subtitle, Modifier.padding(top = 2.dp))
                }
            }
            if (showFavourite && item.favourite) {
                Spacer(Modifier.width(Spacing.s3))
                Icon(
                    painter = painterResource(R.drawable.ic_star_filled),
                    contentDescription = Copy.FAVOURITE,
                    tint = colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        HorizontalDivider(color = colors.borderSoft)
    }
}

@Composable
fun NavigationRow(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    @DrawableRes icon: Int? = null,
) {
    val colors = SesameTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    tint = colors.accentLink,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(Spacing.s4))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.text,
                )
                if (detail != null) MetaText(detail, Modifier.padding(top = 2.dp))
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
