package app.usesesame.android.ui

import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.LoginSummary

object ContentWidth {
    val form = 640.dp
    val browsing = 720.dp
}

private const val HEADER_STACK_FONT_SCALE = 1.5f

@Composable
fun PageHeader(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    display: Boolean = false,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val headerActions = actions
        val stack = headerActions != null && (fontScale >= HEADER_STACK_FONT_SCALE || maxWidth < 340.dp)
        Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s1)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = ControlSize.lg),
            ) {
                if (onBack != null) BackButton(onBack)
                Text(
                    text = title,
                    style = if (display) {
                        MaterialTheme.typography.headlineSmall
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
                    color = SesameTheme.colors.textHeading,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (onBack != null) Spacing.s2 else 0.dp)
                        .semantics { heading() },
                )
                if (!stack && headerActions != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
                        content = headerActions,
                    )
                }
            }
            if (stack) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s1, Alignment.End),
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.s1),
                ) {
                    headerActions.invoke(this)
                }
            }
        }
    }
}

@Composable
private fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(ControlSize.lg)) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = Copy.BACK,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(20.dp).rotate(180f),
        )
    }
}

@Composable
fun HeaderButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
) {
    if (!primary) {
        TextAction(text, onClick, enabled = enabled)
        return
    }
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
        contentPadding = PaddingValues(horizontal = Spacing.s3),
        modifier = Modifier.heightIn(min = ControlSize.lg),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun PageScreen(
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = ContentWidth.form,
    scrolls: Boolean = true,
    bottom: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(SesameTheme.colors.bg)
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .padding(horizontal = Spacing.s4, vertical = Spacing.s3),
        ) {
            if (scrolls) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    header()
                    content()
                }
            } else {
                header()
                Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
            }
            if (bottom != null) {
                HorizontalDivider(Modifier.padding(top = Spacing.s2), color = SesameTheme.colors.borderSoft)
                Column(Modifier.fillMaxWidth().padding(top = Spacing.s3), content = bottom)
            }
        }
    }
}

@Composable
fun TabScreen(
    header: @Composable () -> Unit,
    maxWidth: Dp = ContentWidth.browsing,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .padding(horizontal = Spacing.s4, vertical = Spacing.s3),
        ) {
            header()
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
        }
    }
}

@Composable
fun ScreenFrame(content: @Composable ColumnScope.() -> Unit) {
    PageScreen(header = {}, scrolls = false, content = content)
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
    destructive: Boolean = false,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(Radii.md),
        colors = ButtonDefaults.textButtonColors(
            contentColor = if (destructive) SesameTheme.colors.danger else SesameTheme.colors.accentLink,
            disabledContentColor = SesameTheme.colors.textMuted,
        ),
        modifier = modifier.heightIn(min = ControlSize.lg),
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
internal fun FieldFrame(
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
internal fun FieldBox(
    focused: Boolean,
    contentPadding: PaddingValues = PaddingValues(horizontal = Spacing.s3),
    invalid: Boolean = false,
    inner: @Composable () -> Unit,
) {
    val colors = SesameTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg)
            .background(colors.fieldBg, RoundedCornerShape(Radii.md))
            .border(
                width = if (focused || invalid) 2.dp else 1.dp,
                color = when {
                    invalid -> colors.danger
                    focused -> colors.focusRing
                    else -> colors.borderInput
                },
                shape = RoundedCornerShape(Radii.md),
            )
            .padding(contentPadding),
        contentAlignment = Alignment.CenterStart,
    ) { inner() }
}

@Composable
fun PasswordField(
    input: PasswordInput,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    multiline: Boolean = false,
    autoFocus: Boolean = true,
    invalid: Boolean = false,
    imeAction: Int = EditorInfo.IME_ACTION_DONE,
    onChanged: (() -> Unit)? = null,
    onSubmit: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val submit by rememberUpdatedState(onSubmit)
    val changed by rememberUpdatedState(onChanged)
    val colors = SesameTheme.colors
    val style = MaterialTheme.typography.bodyMedium
    val density = LocalDensity.current
    FieldFrame(label, modifier) { _ ->
        FieldBox(focused, PaddingValues(0.dp), invalid) {
            AndroidView(
                factory = { context ->
                    object : EditText(context) {
                        override fun getAutofillType(): Int = View.AUTOFILL_TYPE_NONE
                    }.apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or
                            (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
                        imeOptions = imeAction
                        isSaveEnabled = false
                        freezesText = false
                        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                        background = null
                        includeFontPadding = false
                        gravity = (if (multiline) Gravity.TOP else Gravity.CENTER_VERTICAL) or Gravity.START
                        if (multiline) minLines = MULTILINE_MIN_LINES
                        typeface = ResourcesCompat.getFont(context, R.font.schibsted_grotesk)
                        fontVariationSettings = "'wght' ${style.fontWeight?.weight ?: Weights.REGULAR}"
                        if (input.initialText.isNotEmpty()) setText(input.initialText)
                        setOnFocusChangeListener { _, hasFocus -> focused = hasFocus }
                        setOnEditorActionListener { _, actionId, _ ->
                            if (actionId == EditorInfo.IME_ACTION_DONE) {
                                submit()
                                true
                            } else {
                                false
                            }
                        }
                        val passwordText = LivePasswordText({ text }, ::wipeEditable, { value -> setText(value) })
                        tag = passwordText
                        input.attach(passwordText)
                        addTextChangedListener(
                            object : TextWatcher {
                                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

                                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

                                override fun afterTextChanged(s: Editable?) {
                                    input.contentChanged()
                                    if (tag != null) changed?.invoke()
                                }
                            },
                        )
                        input.afterWipe = { context.endAutofillSession() }
                        if (autoFocus) {
                            post {
                                requestFocus()
                                context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this, 0)
                            }
                        }
                    }
                },
                update = { view ->
                    with(density) {
                        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, style.fontSize.toPx())
                        view.lineHeight = style.lineHeight.roundToPx()
                        view.minHeight = ControlSize.lg.roundToPx()
                        val vertical = if (multiline) Spacing.s3.roundToPx() else 0
                        view.setPadding(Spacing.s3.roundToPx(), vertical, Spacing.s3.roundToPx(), vertical)
                        view.textCursorDrawable = GradientDrawable().apply {
                            setColor(colors.text.toArgb())
                            setSize(2.dp.roundToPx(), -1)
                        }
                    }
                    view.isEnabled = enabled
                    view.contentDescription = label
                    view.setTextColor(colors.text.toArgb())
                    view.setHintTextColor(colors.textFaint.toArgb())
                    view.highlightColor = colors.accent.copy(alpha = 0.4f).toArgb()
                },
                onRelease = { view ->
                    val text = view.tag as? PasswordText
                    view.tag = null
                    text?.let(input::detach)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private const val MULTILINE_MIN_LINES = 3

private fun wipeEditable(text: CharSequence) {
    if (text !is Editable) return
    val length = text.length
    if (length == 0) return
    text.replace(0, length, String(CharArray(length)))
    text.clear()
}

@Composable
fun FilterField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Search,
) {
    var focused by remember { mutableStateOf(false) }
    FieldFrame(label, modifier) { semanticsModifier ->
        BasicTextField(
            state = state,
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = SesameTheme.colors.text),
            cursorBrush = SolidColor(SesameTheme.colors.text),
            keyboardOptions = KeyboardOptions(imeAction = imeAction, autoCorrectEnabled = false),
            decorator = { inner -> FieldBox(focused, inner = inner) },
            modifier = semanticsModifier
                .fillMaxWidth()
                .outsideAutofill()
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
fun rememberPasswordInput(): PasswordInput {
    val input = remember { PasswordInput() }
    DisposableEffect(input) { onDispose { input.clear() } }
    return input
}

@Composable
fun rememberFilterState(): TextFieldState = remember { TextFieldState() }
