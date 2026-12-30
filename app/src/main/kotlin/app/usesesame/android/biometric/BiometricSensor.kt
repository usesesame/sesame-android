package app.usesesame.android.biometric

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import javax.crypto.Cipher
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

enum class BiometricSensor {
    Ready,
    NothingEnrolled,
    Missing,
}

fun Context.biometricSensor(): BiometricSensor =
    when (getSystemService(BiometricManager::class.java)?.canAuthenticate(BIOMETRIC_STRONG)) {
        BiometricManager.BIOMETRIC_SUCCESS -> BiometricSensor.Ready
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricSensor.NothingEnrolled
        else -> BiometricSensor.Missing
    }

suspend fun Context.askBiometric(title: String, dismissLabel: String, cipher: Cipher): BiometricAnswer =
    suspendCancellableCoroutine { waiting ->
        val signal = CancellationSignal()
        waiting.invokeOnCancellation { signal.cancel() }
        fun answer(answer: BiometricAnswer) {
            if (waiting.isActive) waiting.resume(answer)
        }
        BiometricPrompt.Builder(this)
            .setTitle(title)
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setNegativeButton(dismissLabel, mainExecutor) { _, _ -> answer(BiometricAnswer.Dismissed) }
            .build()
            .authenticate(
                BiometricPrompt.CryptoObject(cipher),
                signal,
                mainExecutor,
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        val confirmed = result.cryptoObject?.cipher
                        answer(
                            if (confirmed == null) {
                                BiometricAnswer.SensorFailed
                            } else {
                                BiometricAnswer.Confirmed(confirmed)
                            },
                        )
                    }

                    override fun onAuthenticationError(code: Int, message: CharSequence?) {
                        answer(biometricErrorAnswer(code))
                    }
                },
            )
    }

internal fun biometricErrorAnswer(code: Int): BiometricAnswer = when (code) {
    BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
    BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED,
    BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT,
    -> BiometricAnswer.Dismissed
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
    -> BiometricAnswer.LockedOut
    else -> BiometricAnswer.SensorFailed
}
