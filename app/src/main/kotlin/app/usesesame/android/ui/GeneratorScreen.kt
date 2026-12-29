package app.usesesame.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.clipboard.CLIPBOARD_CLEAR_MS
import app.usesesame.android.generator.MAX_PASSWORD_LENGTH
import app.usesesame.android.generator.MAX_WORD_COUNT
import app.usesesame.android.generator.MIN_PASSWORD_LENGTH
import app.usesesame.android.generator.MIN_WORD_COUNT
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.generator.Separator
import app.usesesame.android.generator.strengthOf
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import kotlin.math.roundToInt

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
    onClose: () -> Unit,
) {
    TabScreen(
        header = {
            PageHeader(
                title = Copy.GENERATOR,
                actions = { TextAction(Copy.CLOSE, onClose) },
            )
        },
        maxWidth = ContentWidth.form,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .semantics { contentDescription = Copy.GENERATOR_MODE },
        ) {
            ChoiceChip(Copy.GENERATOR_PASSWORD, mode == GeneratorMode.Password) {
                onSelectMode(GeneratorMode.Password)
            }
            ChoiceChip(Copy.GENERATOR_PASSPHRASE, mode == GeneratorMode.Passphrase) {
                onSelectMode(GeneratorMode.Passphrase)
            }
        }
        Spacer(Modifier.height(Spacing.s2))
        FieldBox(focused = false) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code),
                color = SesameTheme.colors.text,
                modifier = Modifier
                    .padding(vertical = Spacing.s3)
                    .semantics { contentDescription = "${Copy.GENERATOR_VALUE}: $value" },
            )
        }
        Spacer(Modifier.height(Spacing.s2))
        if (failed) {
            ErrorText(Copy.GENERATOR_FAILED)
        } else {
            MetaText(Copy.generatorEntropy(entropyBits, strengthOf(entropyBits)))
        }
        Spacer(Modifier.height(Spacing.s4))
        ButtonStack {
            PrimaryButton(Copy.GENERATOR_COPY, onCopy, enabled = value.isNotEmpty())
            SecondaryButton(Copy.GENERATOR_AGAIN, onRegenerate)
        }
        Spacer(Modifier.height(Spacing.s2))
        MetaText(
            text = if (copied) Copy.generatorCopied((CLIPBOARD_CLEAR_MS / 1000).toInt()) else "",
            modifier = Modifier
                .heightIn(min = 18.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        Spacer(Modifier.height(Spacing.s4))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        when (mode) {
            GeneratorMode.Password -> PasswordSettings(password, onPassword)
            GeneratorMode.Passphrase -> PassphraseSettings(passphrase, onPassphrase)
        }
        Spacer(Modifier.height(Spacing.s5))
        }
    }
}

@Composable
private fun PasswordSettings(options: PasswordOptions, onChange: (PasswordOptions) -> Unit) {
    val enabledClasses = listOf(options.lowercase, options.uppercase, options.numbers, options.symbols).count { it }
    SliderRow(
        label = Copy.GENERATOR_LENGTH,
        valueText = Copy.generatorLength(options.length),
        value = options.length,
        min = MIN_PASSWORD_LENGTH,
        max = MAX_PASSWORD_LENGTH,
        onChange = { onChange(options.copy(length = it)) },
    )
    SectionLabel(Copy.GENERATOR_CHARACTERS, Modifier.padding(top = Spacing.s3))
    ToggleRow(Copy.GENERATOR_LOWERCASE, null, options.lowercase, !(options.lowercase && enabledClasses == 1)) {
        onChange(options.copy(lowercase = it))
    }
    ToggleRow(Copy.GENERATOR_UPPERCASE, null, options.uppercase, !(options.uppercase && enabledClasses == 1)) {
        onChange(options.copy(uppercase = it))
    }
    ToggleRow(Copy.GENERATOR_NUMBERS, null, options.numbers, !(options.numbers && enabledClasses == 1)) {
        onChange(options.copy(numbers = it))
    }
    ToggleRow(Copy.GENERATOR_SYMBOLS, null, options.symbols, !(options.symbols && enabledClasses == 1)) {
        onChange(options.copy(symbols = it))
    }
    ToggleRow(Copy.GENERATOR_AMBIGUOUS, Copy.GENERATOR_AMBIGUOUS_HINT, options.avoidAmbiguous, true) {
        onChange(options.copy(avoidAmbiguous = it))
    }
}

@Composable
private fun PassphraseSettings(options: PassphraseOptions, onChange: (PassphraseOptions) -> Unit) {
    SliderRow(
        label = Copy.GENERATOR_WORDS,
        valueText = Copy.generatorWordCount(options.wordCount),
        value = options.wordCount,
        min = MIN_WORD_COUNT,
        max = MAX_WORD_COUNT,
        onChange = { onChange(options.copy(wordCount = it)) },
    )
    SectionLabel(Copy.GENERATOR_SEPARATOR, Modifier.padding(top = Spacing.s3))
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = Copy.GENERATOR_SEPARATOR },
    ) {
        Separator.entries.forEach { separator ->
            ChoiceChip(Copy.separatorLabel(separator), options.separator == separator) {
                onChange(options.copy(separator = separator))
            }
        }
    }
    ToggleRow(Copy.GENERATOR_CAPITALISE, null, options.capitalize, true) {
        onChange(options.copy(capitalize = it))
    }
    ToggleRow(Copy.GENERATOR_NUMBER, Copy.GENERATOR_NUMBER_HINT, options.includeNumber, true) {
        onChange(options.copy(includeNumber = it))
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Int,
    min: Int,
    max: Int,
    onChange: (Int) -> Unit,
) {
    val colors = SesameTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(top = Spacing.s3)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(label, Modifier.weight(1f))
            MetaText(valueText)
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.roundToInt()) },
            valueRange = min.toFloat()..max.toFloat(),
            steps = max - min - 1,
            colors = SliderDefaults.colors(
                thumbColor = colors.accentLink,
                activeTrackColor = colors.accentLink,
                inactiveTrackColor = colors.border,
                activeTickColor = colors.sheet,
                inactiveTickColor = colors.borderInput,
            ),
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
internal fun ToggleRow(
    label: String,
    hint: String?,
    checked: Boolean,
    enabled: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val colors = SesameTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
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
            Spacer(Modifier.size(Spacing.s3))
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = colors.switchOn,
                    checkedBorderColor = colors.switchOn,
                    uncheckedThumbColor = Color.White,
                    uncheckedTrackColor = colors.switchOff,
                    uncheckedBorderColor = colors.switchOff,
                    disabledCheckedThumbColor = Color.White,
                    disabledCheckedTrackColor = colors.switchOn.copy(alpha = 0.5f),
                    disabledCheckedBorderColor = Color.Transparent,
                ),
            )
        }
        HorizontalDivider(color = colors.borderSoft)
    }
}
