package app.usesesame.android.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.remember
import app.usesesame.android.sync.SyncBlocker
import app.usesesame.android.sync.SyncOverview
import app.usesesame.android.theme.SesameTheme
import java.util.concurrent.atomic.AtomicInteger

class SyncJoinProbeActivity : ComponentActivity() {
    val joinRequests = AtomicInteger(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val code = rememberPasswordInput()
            val password = rememberPasswordInput()
            SesameTheme {
                SyncScreen(
                    ui = SyncUi(
                        stage = SyncStage.LinkedNotJoined(probeOverview),
                        kitReadable = false,
                        kitSaved = false,
                    ),
                    actions = probeActions { joinRequests.incrementAndGet() },
                    address = remember { TextFieldState() },
                    websiteCode = rememberPasswordInput(),
                    pairingCode = code,
                    joinPassword = password,
                    keyPassword = rememberPasswordInput(),
                    leavePassword = rememberPasswordInput(),
                )
            }
        }
    }
}

private val probeOverview = SyncOverview(
    configured = true,
    joined = false,
    identityPresent = false,
    official = false,
    serverAddress = "https://sync.example.test",
    serverName = "Example Sync",
    serverFingerprint = null,
    connectionState = "connected",
    deviceName = "Android phone",
    syncAvailable = true,
    blocker = SyncBlocker.None,
    phoneItemCount = 3,
)

private fun probeActions(onJoin: () -> Unit) = SyncActions(
    onBack = {},
    onSelectServer = { _ -> },
    onCheckServer = {},
    onLinkOfficial = {},
    onLinkSelfHosted = {},
    onJoin = onJoin,
    onCancelJoin = {},
    onSyncNow = {},
    onShowBackups = {},
    onRequestLeave = {},
    onStopJoining = {},
    onRequestUnlink = {},
    onRetry = {},
    onReset = {},
    onConfirmLeave = {},
    onConfirmUnlink = {},
    onTakeKey = {},
    onToggleKitReadable = {},
    onSaveKit = {},
    onContinueKit = {},
    onKeepThisPhone = {},
    onKeepOtherDevice = {},
    onReloadConflict = {},
    onRestore = { _ -> },
    onConfirmRestore = {},
    onCancelRestore = {},
)
