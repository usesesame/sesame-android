package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.biometric.BiometricOutcome
import app.usesesame.android.biometric.BiometricUnlock
import app.usesesame.android.biometric.askBiometric
import app.usesesame.android.vault.VaultException
import kotlinx.coroutines.launch

@Composable
fun BiometricRoute(biometric: BiometricUnlock, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val password = rememberPasswordInput()
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    BackHandler { if (!busy) onClose() }
    BiometricPasswordScreen(
        password = password,
        error = error,
        busy = busy,
        onTurnOn = {
            if (!busy && !password.isEmpty) {
                busy = true
                error = null
                val typed = password.consume()
                scope.launch {
                    try {
                        val outcome = biometric.turnOn(typed) { cipher ->
                            context.askBiometric(BiometricCopy.TITLE, Copy.CANCEL, cipher)
                        }
                        error = BiometricCopy.message(outcome)
                        if (outcome == BiometricOutcome.Done) onClose()
                    } catch (failure: VaultException) {
                        error = Copy.errorMessage(failure.kind)
                    } finally {
                        typed.fill(0)
                        busy = false
                    }
                }
            }
        },
        onBack = { if (!busy) onClose() },
    )
}

@Composable
fun BiometricPasswordScreen(
    password: PasswordInput,
    error: String?,
    busy: Boolean,
    onTurnOn: () -> Unit,
    onBack: () -> Unit,
) {
    PasswordScreen(
        title = BiometricCopy.TITLE,
        body = BiometricCopy.PASSWORD_BODY,
        actionLabel = BiometricCopy.TURN_ON,
        password = password,
        error = error,
        busy = busy,
        onAction = onTurnOn,
        secondaryLabel = null,
        onSecondary = {},
        onBack = onBack,
    )
}

object BiometricCopy {
    const val TITLE = "Unlock with fingerprint or face"
    const val PASSWORD_BODY = "Enter your master password to turn this on."
    const val TURN_ON = "Turn on"
    const val USE = "Use fingerprint or face"
    const val PROMPT_TITLE = "Unlock Sesame"
    const val PROMPT_DISMISS = "Use master password"
    const val NOTHING_ENROLLED = "Add a fingerprint or face in Android settings first"
    const val ENROLL_UNAVAILABLE = "Open Android settings and add a fingerprint or face there."
    const val OFF_AFTER_UPDATE =
        "This update turned off unlocking with your fingerprint, face or phone PIN. Use your master password or recovery kit."
    private const val LOCKED_OUT = "Too many tries. Try again later."
    private const val SENSOR_FAILED = "The sensor didn't work. Try again."
    private const val TURNED_OFF =
        "Your password or fingerprints changed. Enter your master password, then turn this on again in Settings."

    fun message(outcome: BiometricOutcome): String? = when (outcome) {
        BiometricOutcome.Done, BiometricOutcome.Dismissed -> null
        BiometricOutcome.LockedOut -> LOCKED_OUT
        BiometricOutcome.SensorFailed -> SENSOR_FAILED
        BiometricOutcome.TurnedOff -> TURNED_OFF
    }
}
