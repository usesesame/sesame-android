package app.usesesame.android.autofill

import android.app.Activity
import android.app.assist.AssistStructure
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.View
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.usesesame.android.biometric.BiometricAnswer
import app.usesesame.android.biometric.BiometricOutcome
import app.usesesame.android.biometric.askBiometric
import app.usesesame.android.session.ReleaseFlow
import app.usesesame.android.sesame
import app.usesesame.android.ui.SesameAppTheme
import app.usesesame.android.ui.BiometricCopy
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.FillConfirmScreen
import app.usesesame.android.ui.FillHeader
import app.usesesame.android.ui.FillPickScreen
import app.usesesame.android.ui.FillRefusedScreen
import app.usesesame.android.ui.PasswordScreen
import app.usesesame.android.ui.ScreenFrame
import app.usesesame.android.ui.applySecureWindow
import app.usesesame.android.ui.endAutofillSession
import app.usesesame.android.ui.rememberFilterState
import app.usesesame.android.ui.rememberPasswordInput
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.ReleasedLogin
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class FillActivity : ComponentActivity() {
    private var releaseFlow: ReleaseFlow? = null
    private var finishedWithResult = false
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            cancelAndFinish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecureWindow(hideOverlays = true)
        ContextCompat.registerReceiver(
            this,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    cancelAndFinish()
                }
            },
        )
        val outcome = readStructure()?.let {
            refuseIfRequesterChanged(FillContext.evaluate(this, it), SuggestionIntent.requester(intent))
        }
        setContent {
            SesameAppTheme(this) {
                when (outcome) {
                    is FillContextResult.Ready -> FillFlowScreen(outcome)
                    is FillContextResult.Refused -> FillRefusedScreen(
                        Copy.refusalMessage(outcome.refusal),
                        onClose = { cancelAndFinish() },
                    )
                    null -> FillRefusedScreen(
                        Copy.refusalMessage(FillRefusal.UnsafeRequester(RefusalReason.NoPackage)),
                        onClose = { cancelAndFinish() },
                    )
                }
            }
        }
        findViewById<View>(android.R.id.content).filterTouchesWhenObscured = true
        window.decorView.filterTouchesWhenObscured = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) sesame.clipboard.settle(windowFocused = true)
    }

    override fun onPause() {
        endAutofillSession()
        super.onPause()
    }

    override fun finish() {
        endAutofillSession()
        super.finish()
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing && !isChangingConfigurations) cancelAndFinish()
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        if (!isChangingConfigurations) releaseFlow?.cancel()
        super.onDestroy()
    }

    private fun readStructure(): AssistStructure? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE, AssistStructure::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(AutofillManager.EXTRA_ASSIST_STRUCTURE)
        }

    private fun cancelAndFinish() {
        if (finishedWithResult) return
        finishedWithResult = true
        releaseFlow?.cancel()
        setResult(Activity.RESULT_CANCELED)
        finish()
    }

    private fun deliver(released: ReleasedLogin, ready: FillContextResult.Ready) {
        if (finishedWithResult) {
            released.wipe()
            return
        }
        finishedWithResult = true
        val builder = Dataset.Builder()
        if (ready.usernameId != null && released.username.isNotEmpty()) {
            builder.setValue(ready.usernameId, AutofillValue.forText(String(released.username, Charsets.UTF_8)))
        }
        if (ready.passwordId != null) {
            builder.setValue(ready.passwordId, AutofillValue.forText(String(released.password, Charsets.UTF_8)))
        }
        released.wipe()
        val result = Intent().putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            result.putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT_EPHEMERAL_DATASET, true)
        }
        setResult(Activity.RESULT_OK, result)
        finish()
    }

    @Composable
    private fun FillFlowScreen(ready: FillContextResult.Ready) {
        val app = remember { sesame }
        val scope = rememberCoroutineScope()
        val requester = ready.requester
        val shownName = Copy.fillName(requester)
        val shownDetail = Copy.fillDetail(requester)
        val flow = remember { ReleaseFlow(app.sessions).also { releaseFlow = it } }
        var unlocked by remember { mutableStateOf(app.sessions.isUnlocked()) }
        var logins by remember { mutableStateOf<List<LoginSummary>?>(null) }
        var keptToOneAddress by remember { mutableStateOf<List<LoginSummary>>(emptyList()) }
        var selected by remember { mutableStateOf<LoginSummary?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        val password = rememberPasswordInput()
        val biometricOn = remember { app.biometric.isOn }
        var askingBiometric by remember { mutableStateOf(false) }
        var offerBiometric by remember { mutableStateOf(biometricOn && !unlocked) }

        fun unlockWithBiometric() {
            if (busy || askingBiometric) return
            askingBiometric = true
            error = null
            scope.launch {
                try {
                    val outcome = app.biometric.unlock { cipher ->
                        askBiometric(BiometricCopy.PROMPT_TITLE, BiometricCopy.PROMPT_DISMISS, cipher)
                            .also { busy = it is BiometricAnswer.Confirmed }
                    }
                    if (outcome == BiometricOutcome.Done) unlocked = true
                    error = BiometricCopy.message(outcome)
                } catch (failure: VaultException) {
                    error = Copy.errorMessage(failure.kind)
                } finally {
                    askingBiometric = false
                    busy = false
                }
            }
        }

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            if (offerBiometric) unlockWithBiometric()
            offerBiometric = false
        }
        val filter = rememberFilterState()

        DisposableEffect(app) {
            val remove = app.sessions.addLockListener {
                unlocked = false
                logins = null
                keptToOneAddress = emptyList()
                selected = null
            }
            onDispose { remove() }
        }

        LaunchedEffect(unlocked) {
            if (unlocked && logins == null) {
                try {
                    val (offered, kept) = withContext(Dispatchers.Default) {
                        app.sessions.withSession { session ->
                            val found = session.loginsFor(requester.target, requester.label)
                            val kept = if (found.isEmpty()) {
                                session.loginsKeptToOneAddress(requester.target)
                            } else {
                                emptyList()
                            }
                            loginsToOffer(found, fillsPassword = ready.passwordId != null) to kept
                        }
                    }
                    selected = suggestedLogin(
                        offered,
                        SuggestionIntent.loginId(intent),
                        onWebsite = requester.site != null,
                    )
                    keptToOneAddress = kept
                    logins = offered
                } catch (_: VaultException) {
                    unlocked = false
                }
            }
        }

        val chosen = selected
        val available = logins
        when {
            !unlocked -> PasswordScreen(
                title = Copy.fillTitle(shownName),
                body = null,
                actionLabel = Copy.UNLOCK,
                password = password,
                error = error,
                busy = busy,
                onAction = {
                    if (!password.isEmpty && !busy) {
                        busy = true
                        error = null
                        val bytes = password.consume()
                        scope.launch {
                            try {
                                withContext(Dispatchers.Default) {
                                    app.sessions.unlock(app.repository.vaultPath, bytes)
                                }
                                unlocked = true
                            } catch (failure: Exception) {
                                val kind = (failure as? VaultException)?.kind ?: VaultErrorKind.Internal
                                error = Copy.errorMessage(kind)
                            } finally {
                                busy = false
                            }
                        }
                    }
                },
                secondaryLabel = if (biometricOn) BiometricCopy.USE else null,
                onSecondary = { unlockWithBiometric() },
                autoFocus = !biometricOn,
                onBack = if (busy) null else ({ cancelAndFinish() }),
                header = {
                    FillHeader(
                        shownName,
                        shownDetail,
                        onBack = if (busy) null else ({ cancelAndFinish() }),
                    )
                },
            )

            chosen != null -> FillConfirmScreen(
                appLabel = shownName,
                packageName = shownDetail,
                login = chosen,
                fillsPassword = ready.passwordId != null,
                error = error,
                busy = busy,
                onFill = {
                    if (!busy) {
                        busy = true
                        error = null
                        scope.launch {
                            try {
                                val released = withContext(Dispatchers.Default) {
                                    flow.release(chosen.id, requester.target)
                                }
                                deliver(released, ready)
                            } catch (failure: Exception) {
                                val kind = (failure as? VaultException)?.kind ?: VaultErrorKind.Internal
                                error = Copy.errorMessage(kind)
                                busy = false
                            }
                        }
                    }
                },
                onCancel = { cancelAndFinish() },
            )

            available != null -> FillPickScreen(
                appLabel = shownName,
                packageName = shownDetail,
                logins = available,
                filter = filter,
                error = error,
                onPick = {
                    error = null
                    selected = it
                },
                onCancel = { cancelAndFinish() },
                emptyMessage = Copy.noLoginToFill(requester.site?.host, keptToOneAddress),
            )

            else -> ScreenFrame {}
        }
    }
}
