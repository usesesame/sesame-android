package app.usesesame.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.clipboard.CLIPBOARD_CLEAR_MS
import app.usesesame.android.generator.MAX_PASSWORD_LENGTH
import app.usesesame.android.generator.MAX_WORD_COUNT
import app.usesesame.android.generator.MIN_PASSWORD_LENGTH
import app.usesesame.android.generator.MIN_WORD_COUNT
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.strengthOf
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.StageColors
import app.usesesame.android.theme.Weights

@Composable
fun GeneratorScreen(
    mode: GeneratorMode,
    onSelectMode: (GeneratorMode) -> Unit,
    password: PasswordOptions,
    onPassword: (PasswordOptions) -> Unit,
    passphrase: PassphraseOptions,
    onPassphrase: (PassphraseOptions) -> Unit,
    value: String,
    entropyBits: Int,
    copied: Boolean,
    failed: Boolean,
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
) {
    val toasts = rememberToasts()
    TabScreen(
        header = { PageHeader(Copy.GENERATOR, display = true) },
        maxWidth = ContentWidth.form,
        toast = {
            NoticeToast(
                notice = if (copied) Copy.generatorCopied((CLIPBOARD_CLEAR_MS / 1000).toInt()) else null,
                toasts = toasts,
            )
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.s5),
        ) {
            Segments(
                options = GeneratorMode.entries,
                selected = mode,
                label = {
                    when (it) {
                        GeneratorMode.Password -> Copy.GENERATOR_PASSWORD
                        GeneratorMode.Passphrase -> Copy.GENERATOR_PASSPHRASE
                    }
                },
                description = Copy.GENERATOR_MODE,
                onSelect = onSelectMode,
            )
            GeneratorStage(value, entropyBits, failed, onRegenerate) {
                toasts.again()
                onCopy()
            }
            Card(Modifier.glideIn(3)) {
                when (mode) {
                    GeneratorMode.Password -> PasswordSettings(password, onPassword)
                    GeneratorMode.Passphrase -> PassphraseSettings(passphrase, onPassphrase)
                }
            }
        }
    }
}

@Composable
private fun GeneratorStage(
    value: String,
    entropyBits: Int,
    failed: Boolean,
    onRegenerate: () -> Unit,
    onCopy: () -> Unit,
) {
    val strength = strengthOf(entropyBits)
    var turns by remember { mutableIntStateOf(0) }
    val turn by animateFloatAsState(
        targetValue = turns * 180f,
        animationSpec = tween(Motion.ENTER, easing = Motion.Glide),
        label = "new",
    )
    StageCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                if (!failed) {
                    Pins(strength)
                    Text(
                        text = Copy.generatorStrength(strength),
                        style = MaterialTheme.typography.labelMedium,
                        color = StageColors.ink,
                    )
                }
            }
            Key(
                onClick = { turns += 1; onRegenerate() },
                colors = stageKey(),
                contentPadding = PaddingValues(horizontal = 14.dp),
                modifier = Modifier.semantics { contentDescription = Copy.GENERATOR_AGAIN },
            ) { ink ->
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = null,
                    tint = ink,
                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turn },
                )
                Spacer(Modifier.width(Spacing.s2))
                KeyLabel(Copy.GENERATOR_NEW, ink)
            }
        }
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp).padding(vertical = Spacing.s4),
        ) {
            if (failed) {
                Text(
                    text = Copy.GENERATOR_FAILED,
                    style = MaterialTheme.typography.bodyMedium,
                    color = StageColors.warn,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            } else {
                Text(
                    text = coloured(value),
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = SesameFonts.code,
                        fontWeight = FontWeight(Weights.REGULAR),
                    ),
                    color = StageColors.ink,
                    modifier = Modifier.semantics { contentDescription = "${Copy.GENERATOR_VALUE}: $value" },
                )
            }
        }
        Key(onCopy, goldKey(), Modifier.fillMaxWidth(), enabled = value.isNotEmpty()) { ink ->
            KeyLabel(Copy.GENERATOR_COPY, ink)
        }
    }
}

private const val BREAK_HERE = '\u200B'

private fun stageKey() = KeyColors(StageColors.soft, StageColors.softPress, StageColors.ink)

private fun coloured(value: String): AnnotatedString = buildAnnotatedString {
    value.forEach { character ->
        val tone = when {
            character.isDigit() -> StageColors.gold
            character.isLetter() -> StageColors.ink
            else -> StageColors.mark
        }
        withStyle(SpanStyle(color = tone)) { append(character) }
        if (!character.isLetterOrDigit()) append(BREAK_HERE)
    }
}

@Composable
private fun PasswordSettings(options: PasswordOptions, onChange: (PasswordOptions) -> Unit) {
    val chosen = listOf(options.lowercase, options.uppercase, options.numbers, options.symbols).count { it }
    NumberRow(Copy.GENERATOR_LENGTH, options.length, MIN_PASSWORD_LENGTH..MAX_PASSWORD_LENGTH) {
        onChange(options.copy(length = it))
    }
    SettingLabel(Copy.GENERATOR_CHARACTERS)
    CheckGrid {
        CheckCell(Copy.GENERATOR_UPPERCASE, options.uppercase, !(options.uppercase && chosen == 1)) {
            onChange(options.copy(uppercase = it))
        }
        CheckCell(Copy.GENERATOR_LOWERCASE, options.lowercase, !(options.lowercase && chosen == 1)) {
            onChange(options.copy(lowercase = it))
        }
        CheckCell(Copy.GENERATOR_NUMBERS, options.numbers, !(options.numbers && chosen == 1)) {
            onChange(options.copy(numbers = it))
        }
        CheckCell(Copy.GENERATOR_SYMBOLS, options.symbols, !(options.symbols && chosen == 1)) {
            onChange(options.copy(symbols = it))
        }
    }
    ToggleRow(
        label = Copy.GENERATOR_AMBIGUOUS,
        hint = Copy.GENERATOR_AMBIGUOUS_HINT,
        checked = options.avoidAmbiguous,
        enabled = true,
        modifier = Modifier.padding(vertical = Spacing.s2),
    ) { onChange(options.copy(avoidAmbiguous = it)) }
}

@Composable
private fun PassphraseSettings(options: PassphraseOptions, onChange: (PassphraseOptions) -> Unit) {
    NumberRow(Copy.GENERATOR_WORDS, options.wordCount, MIN_WORD_COUNT..MAX_WORD_COUNT) {
        onChange(options.copy(wordCount = it))
    }
    SettingLabel(Copy.GENERATOR_SEPARATOR)
    Segments(
        options = Separator.entries,
        selected = options.separator,
        label = Copy::separatorLabel,
        description = Copy.GENERATOR_SEPARATOR,
        onSelect = { onChange(options.copy(separator = it)) },
    )
    Spacer(Modifier.height(Spacing.s3))
    CheckGrid {
        CheckCell(Copy.GENERATOR_CAPITALISE, options.capitalize, true) { onChange(options.copy(capitalize = it)) }
        CheckCell(Copy.GENERATOR_NUMBER, options.includeNumber, true) { onChange(options.copy(includeNumber = it)) }
    }
    Spacer(Modifier.height(Spacing.s4))
}

@Composable
private fun SettingLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = SesameTheme.colors.text,
        modifier = Modifier.padding(top = Spacing.s2, bottom = Spacing.s2).semantics { heading() },
    )
}

@Composable
private fun CheckGrid(content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
        verticalArrangement = Arrangement.spacedBy(Spacing.s2),
        maxItemsInEachRow = if (LocalDensity.current.fontScale >= 1.5f) 1 else 2,
        modifier = Modifier.fillMaxWidth(),
        content = content,
    )
}

@Composable
private fun FlowRowScope.CheckCell(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    CheckKey(label, checked, enabled, onChange, Modifier.weight(1f))
}

@Composable
private fun NumberRow(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f),
            )
            Stepper(value, range, Copy.fewer(label), Copy.more(label), onChange)
        }
        NumberSlider(value, range, label, onChange)
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    hint: String?,
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(vertical = Spacing.s2),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) colors.text else colors.textMuted,
            )
            if (hint != null) MetaText(hint, Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.size(Spacing.s4))
        SwitchMark(checked, enabled)
    }
}
