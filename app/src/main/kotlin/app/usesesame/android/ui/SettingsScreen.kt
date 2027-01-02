package app.usesesame.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.usesesame.android.biometric.BiometricSensor
import app.usesesame.android.theme.Spacing

@Composable
fun SettingsScreen(
    autofillSelected: Boolean,
    settingsError: String? = null,
    onOpenAutofillSettings: () -> Unit,
    onOpenFolders: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenPasswordChange: () -> Unit = {},
    onOpenRecovery: () -> Unit = {},
    onOpenPcLink: (() -> Unit)? = null,
    pcLinkDetail: String? = null,
    onOpenSync: () -> Unit = {},
    syncDetail: String? = null,
    onOpenAppSettings: () -> Unit = {},
    biometricSensor: BiometricSensor = BiometricSensor.Missing,
    biometricOn: Boolean = false,
    onBiometric: (Boolean) -> Unit = {},
    onEnrollBiometric: () -> Unit = {},
    onRemoveVault: () -> Unit = {},
) {
    TabScreen(
        header = {
            PageHeader(Copy.SETTINGS, display = true)
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            ErrorText(settingsError, Modifier.padding(top = Spacing.s2))
            SettingsGroup(
                Copy.SECTION_VAULT,
                { NavigationRow(Copy.FOLDERS, onOpenFolders) },
                { NavigationRow(ImportCopy.OPEN_ACTION, onOpenImport) },
                onOpenPcLink?.let { open ->
                    { NavigationRow(PcLinkCopy.SETTINGS_ENTRY, open, detail = pcLinkDetail) }
                },
                { NavigationRow(SyncCopy.SETTINGS_ENTRY, onOpenSync, detail = syncDetail) },
            )
            SettingsGroup(
                Copy.SECTION_SECURITY,
                *biometricRow(biometricSensor, biometricOn, onBiometric, onEnrollBiometric),
                { NavigationRow(Copy.RECOVERY_KIT, onOpenRecovery) },
                { NavigationRow(PasswordChangeCopy.TITLE, onOpenPasswordChange) },
                {
                    NavigationRow(
                        label = Copy.AUTOFILL,
                        onClick = onOpenAutofillSettings,
                        detail = if (autofillSelected) Copy.AUTOFILL_SELECTED else Copy.AUTOFILL_NOT_SELECTED,
                    )
                },
            )
            SettingsGroup(Copy.SECTION_APP, { NavigationRow(Copy.APP_SETTINGS, onOpenAppSettings) })
            TextAction(
                RemoveVaultCopy.TITLE,
                onRemoveVault,
                Modifier.padding(top = Spacing.s5).offset(x = -Spacing.s3),
                destructive = true,
            )
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

private fun biometricRow(
    sensor: BiometricSensor,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    onEnroll: () -> Unit,
): Array<@Composable () -> Unit> = when (sensor) {
    BiometricSensor.Ready -> arrayOf({ ToggleRow(BiometricCopy.TITLE, null, on, enabled = true, onChange = onChange) })
    BiometricSensor.NothingEnrolled ->
        arrayOf({ NavigationRow(BiometricCopy.TITLE, onEnroll, detail = BiometricCopy.NOTHING_ENROLLED) })
    BiometricSensor.Missing -> emptyArray()
}

@Composable
private fun SettingsGroup(label: String, vararg rows: (@Composable () -> Unit)?) {
    SectionLabel(label, Modifier.padding(top = Spacing.s5, bottom = Spacing.s3))
    CardList(rows.filterNotNull()) { row -> row() }
}
