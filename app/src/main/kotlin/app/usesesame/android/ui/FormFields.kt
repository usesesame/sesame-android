package app.usesesame.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing

private const val MULTILINE_MIN = 3
private const val MULTILINE_MAX = 8

private fun TextEntry.keyboard(): KeyboardType = when (this) {
    TextEntry.Plain -> KeyboardType.Text
    TextEntry.Email -> KeyboardType.Email
    TextEntry.Phone -> KeyboardType.Phone
    TextEntry.Url -> KeyboardType.Uri
    TextEntry.Number -> KeyboardType.Number
}

@Composable
fun TextInputField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    maxLength: Int = Int.MAX_VALUE,
    multiline: Boolean = false,
    monospace: Boolean = false,
    entry: TextEntry = TextEntry.Plain,
    choices: List<String> = emptyList(),
) {
    var focused by remember { mutableStateOf(false) }
    val base = MaterialTheme.typography.bodyMedium
    val style = base.copy(
        color = SesameTheme.colors.text,
        fontFamily = if (monospace) SesameFonts.code else base.fontFamily,
    )
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s1)) {
        FieldFrame(label, Modifier) { semanticsModifier ->
            BasicTextField(
                state = state,
                lineLimits = if (multiline) {
                    TextFieldLineLimits.MultiLine(minHeightInLines = MULTILINE_MIN, maxHeightInLines = MULTILINE_MAX)
                } else {
                    TextFieldLineLimits.SingleLine
                },
                inputTransformation = if (maxLength < Int.MAX_VALUE) InputTransformation.maxLength(maxLength) else null,
                textStyle = style,
                cursorBrush = SolidColor(SesameTheme.colors.text),
                keyboardOptions = KeyboardOptions(
                    keyboardType = entry.keyboard(),
                    imeAction = if (multiline) ImeAction.Default else ImeAction.Next,
                    autoCorrectEnabled = entry == TextEntry.Plain && !monospace,
                ),
                decorator = { inner ->
                    FieldBox(
                        focused = focused,
                        contentPadding = PaddingValues(
                            horizontal = if (choices.isEmpty()) Spacing.s3 else 0.dp,
                            vertical = if (multiline) Spacing.s3 else 0.dp,
                        ),
                        invalid = error != null,
                    ) {
                        if (choices.isEmpty()) {
                            inner()
                        } else {
                            ChoiceField(state, label, choices, inner)
                        }
                    }
                },
                modifier = semanticsModifier
                    .fillMaxWidth()
                    .outsideAutofill()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        ErrorText(error)
        if (hint != null) MetaText(hint)
    }
}

@Composable
private fun ChoiceField(
    state: TextFieldState,
    label: String,
    choices: List<String>,
    inner: @Composable () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    BoxWithConstraints {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).padding(start = Spacing.s3)) { inner() }
            IconKey(R.drawable.ic_chevron_down, Copy.chooseAction(label), { open = true })
        }
        Menu(open, MenuPlace.BelowStart, onDismiss = { open = false }, width = maxWidth) {
            choices.forEach { choice ->
                MenuRow(
                    label = choice,
                    onClick = {
                        state.setTextAndPlaceCursorAtEnd(choice)
                        open = false
                    },
                    chosen = state.text.toString() == choice,
                )
            }
        }
    }
}

@Composable
fun <T> SelectField(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: (T) -> String,
    hint: String,
    onSelect: (T) -> Unit,
) {
    val colors = SesameTheme.colors
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(Motion.MARKER, easing = Motion.Glide),
        label = "chevron",
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s1)) {
        FieldFrame(label, Modifier) { semanticsModifier ->
            BoxWithConstraints(
                semanticsModifier.semantics { stateDescription = optionLabel(selected) }.clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = Copy.chooseAction(label),
                    role = Role.DropdownList,
                ) { open = true },
            ) {
                FieldBox(focused = open) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = optionLabel(selected),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.text,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_down),
                            contentDescription = null,
                            tint = colors.textSoft,
                            modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turn },
                        )
                    }
                }
                Menu(open, MenuPlace.BelowStart, onDismiss = { open = false }, width = maxWidth) {
                    options.forEach { option ->
                        MenuRow(
                            label = optionLabel(option),
                            onClick = {
                                open = false
                                onSelect(option)
                            },
                            chosen = option == selected,
                        )
                    }
                }
            }
        }
        MetaText(hint)
    }
}

@Composable
fun FormColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.s4),
        content = content,
    )
}

@Composable
fun ValueRow(label: String, value: String, onClick: () -> Unit) {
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
                MetaText(label)
                Text(
                    text = value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.text,
                    modifier = Modifier.padding(top = 2.dp),
                )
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
