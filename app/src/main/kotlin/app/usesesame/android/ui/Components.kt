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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.core.content.res.ResourcesCompat
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.LoginSummary
import kotlinx.coroutines.launch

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
                        MaterialTheme.typography.titleLarge
                    },
                    color = SesameTheme.colors.text,
                    modifier = Modifier
                        .weight(1f)
                        .offset(x = if (onBack != null) -Spacing.s2 else 0.dp)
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
    IconKey(R.drawable.ic_chevron_right, Copy.BACK, onClick, Modifier.offset(x = -Spacing.s3), turn = 180f)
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
    Key(onClick, goldKey(), enabled = enabled, contentPadding = PaddingValues(horizontal = Spacing.s4)) { ink ->
        KeyLabel(text, ink)
    }
}

internal val SheetMargin = 6.dp

@Composable
internal fun Modifier.sheet(): Modifier {
    val door = LocalDoor.current
    return onGloballyPositioned { place -> door?.furnish(Rect(place.positionInRoot(), place.size.toSize())) }
        .clip(RoundedCornerShape(Radii.sheet))
        .background(SesameTheme.colors.sheet)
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
            .background(SesameTheme.colors.frame)
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
            .padding(start = SheetMargin, end = SheetMargin, bottom = SheetMargin)
            .sheet(),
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
                    Box(Modifier.glideIn(1).padding(bottom = Spacing.s2)) { header() }
                    Column(Modifier.fillMaxWidth().glideIn(2), content = content)
                }
            } else {
                Box(Modifier.glideIn(1).padding(bottom = Spacing.s2)) { header() }
                Column(modifier = Modifier.weight(1f).fillMaxWidth().glideIn(2), content = content)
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
    toast: (@Composable () -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxSize()
                .padding(horizontal = Spacing.s4)
                .padding(top = Spacing.s3),
        ) {
            Box(Modifier.glideIn(1).padding(bottom = Spacing.s2)) { header() }
            Box(modifier = Modifier.weight(1f).fillMaxWidth().glideIn(2), content = content)
        }
        if (toast != null) Box(Modifier.align(Alignment.BottomCenter)) { toast() }
    }
}

@Composable
fun ScreenFrame(content: @Composable ColumnScope.() -> Unit) {
    PageScreen(header = {}, scrolls = false, content = content)
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) {
    Text(
        text = text,
        textAlign = textAlign,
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
        style = MaterialTheme.typography.titleMedium,
        color = SesameTheme.colors.text,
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
    Key(onClick, goldKey(), modifier.fillMaxWidth(), enabled) { ink -> KeyLabel(text, ink) }
}

@Composable
fun DangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Key(onClick, dangerKey(), modifier.fillMaxWidth(), enabled) { ink -> KeyLabel(text, ink) }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Key(onClick, softKey(), modifier.fillMaxWidth(), enabled) { ink -> KeyLabel(text, ink) }
}

@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
) {
    val colors = SesameTheme.colors
    val ink = when {
        !enabled -> colors.offInk
        destructive -> colors.danger
        else -> colors.accentLink
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clickable(
                interactionSource = null,
                indication = PressFeel(0.97f, colors.fieldRing, colors.wash, Radii.md),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .defaultMinSize(minWidth = ControlSize.lg, minHeight = ControlSize.lg)
            .padding(horizontal = Spacing.s3),
    ) {
        KeyLabel(text, ink)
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
    rest: Color = SesameTheme.colors.fieldBg,
    inner: @Composable () -> Unit,
) {
    val colors = SesameTheme.colors
    val shape = RoundedCornerShape(Radii.key)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg)
            .background(if (focused) colors.fieldFocus else rest, shape)
            .border(
                width = 1.5.dp,
                color = when {
                    invalid -> colors.danger
                    focused -> colors.fieldRing
                    else -> Color.Transparent
                },
                shape = shape,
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
    val door = LocalDoor.current
    val scope = rememberCoroutineScope()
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
                            scope.launch {
                                door?.awaitShut()
                                post {
                                    requestFocus()
                                    context.getSystemService(InputMethodManager::class.java)?.showSoftInput(this@apply, 0)
                                }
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
                    view.setHintTextColor(colors.textMuted.toArgb())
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .let { if (onClick != null) it.clickable(onClick = onClick) else it }
                .padding(vertical = Spacing.s2),
        ) {
            ItemAvatar(login.title, ItemKind.Login)
            ItemTitle(login.title, login.username, Modifier.weight(1f))
        }
    }
}

@Composable
private fun LoginGroupLabel(text: String) {
    MetaText(text, Modifier.padding(top = Spacing.s4, bottom = Spacing.s1).semantics { heading() })
}

@Composable
fun LoginList(
    logins: List<LoginSummary>,
    onPick: ((LoginSummary) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val (suggested, others) = logins.partition { it.likely }
    val grouped = suggested.isNotEmpty() && others.isNotEmpty()
    LazyColumn(modifier = modifier.fillMaxWidth()) {
        if (grouped) item(key = "suggested") { LoginGroupLabel(Copy.SUGGESTED) }
        items(items = suggested, key = { it.id }) { login ->
            LoginRow(login, onPick?.let { pick -> { pick(login) } })
        }
        if (grouped) item(key = "others") { LoginGroupLabel(Copy.OTHER_LOGINS) }
        items(items = others, key = { it.id }) { login ->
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
