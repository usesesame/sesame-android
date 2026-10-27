package app.usesesame.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.LoginSummary

@Composable
private fun Modifier.screenSurface(): Modifier = this
    .fillMaxSize()
    .background(SesameTheme.colors.bg)
    .safeDrawingPadding()

@Composable
fun ScreenFrame(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .screenSurface()
            .padding(horizontal = Spacing.s4, vertical = Spacing.s5),
        content = content,
    )
}

@Composable
fun ScrollingScreenFrame(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .screenSurface()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = Spacing.s4, vertical = Spacing.s5),
        content = content,
    )
}

@Composable
fun AnchoredScreenFrame(
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .screenSurface()
            .padding(horizontal = Spacing.s4, vertical = Spacing.s5),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            content = content,
        )
        Spacer(Modifier.height(Spacing.s4))
        bottom()
    }
}

@Composable
fun ScreenTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = SesameTheme.colors.textHeading,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = SesameTheme.colors.text,
        modifier = modifier,
    )
}

@Composable
fun MetaText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = SesameTheme.colors.textMuted,
        modifier = modifier,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = SesameTheme.colors.textHeading,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun ErrorText(text: String?, modifier: Modifier = Modifier) {
    if (text == null) return
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = SesameTheme.colors.danger,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(Radii.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = SesameTheme.colors.accent,
            contentColor = SesameTheme.colors.onAccent,
            disabledContainerColor = SesameTheme.colors.accent.copy(alpha = 0.5f),
            disabledContentColor = SesameTheme.colors.onAccent,
        ),
        contentPadding = PaddingValues(horizontal = Spacing.s5),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(Radii.md),
        colors = ButtonDefaults.buttonColors(
            containerColor = SesameTheme.colors.secondaryButton,
            contentColor = SesameTheme.colors.text,
            disabledContainerColor = SesameTheme.colors.secondaryButton,
            disabledContentColor = SesameTheme.colors.textMuted,
        ),
        border = BorderStroke(1.dp, SesameTheme.colors.border),
        contentPadding = PaddingValues(horizontal = Spacing.s5),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(Radii.md),
        colors = ButtonDefaults.textButtonColors(
            contentColor = SesameTheme.colors.accentLink,
            disabledContentColor = SesameTheme.colors.textMuted,
        ),
        modifier = modifier.heightIn(min = ControlSize.lg),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun FieldFrame(
    label: String,
    modifier: Modifier,
    field: @Composable (Modifier) -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.s2)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = SesameTheme.colors.textMuted,
        )
        field(Modifier.semantics { contentDescription = label })
    }
}

@Composable
internal fun FieldBox(focused: Boolean, inner: @Composable () -> Unit) {
    val colors = SesameTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg)
            .background(colors.fieldBg, RoundedCornerShape(Radii.md))
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) colors.focusRing else colors.borderInput,
                shape = RoundedCornerShape(Radii.md),
            )
            .padding(horizontal = Spacing.s3),
        contentAlignment = Alignment.CenterStart,
    ) { inner() }
}

@Composable
fun PasswordField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onSubmit: () -> Unit = {},
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    FieldFrame(label, modifier) { semanticsModifier ->
        BasicSecureTextField(
            state = state,
            enabled = enabled,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = SesameTheme.colors.text),
            cursorBrush = SolidColor(SesameTheme.colors.text),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
                autoCorrectEnabled = false,
            ),
            onKeyboardAction = { onSubmit() },
            decorator = { inner -> FieldBox(focused, inner) },
            modifier = semanticsModifier
                .fillMaxWidth()
                .let { if (focusRequester != null) it.focusRequester(focusRequester) else it }
                .onFocusChanged { focused = it.isFocused },
        )
    }
}

@Composable
fun FilterField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    FieldFrame(label, modifier) { semanticsModifier ->
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = SesameTheme.colors.text),
            cursorBrush = SolidColor(SesameTheme.colors.text),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            decorator = { inner -> FieldBox(focused, inner) },
            modifier = semanticsModifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused },
        )
    }
}

@Composable
fun LoginRow(login: LoginSummary, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .let { if (onClick != null) it.clickable(onClick = onClick) else it }
                .padding(vertical = Spacing.s3),
        ) {
            Text(
                text = login.title,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (login.username.isNotEmpty()) {
                MetaText(login.username, Modifier.padding(top = 2.dp))
            }
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun LoginList(
    logins: List<LoginSummary>,
    onPick: ((LoginSummary) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        items(items = logins, key = { it.id }) { login ->
            LoginRow(login, onPick?.let { pick -> { pick(login) } })
        }
    }
}

@Composable
fun ButtonStack(content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2), content = content)
}

@Composable
fun rememberPasswordState(): TextFieldState = remember { TextFieldState() }

@Composable
fun rememberFilterState(): TextFieldState = remember { TextFieldState() }
