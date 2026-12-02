package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.io.IOException
import uniffi.sesame_mobile.SyncConflictChoice

@Composable
fun SyncRoute(
    model: SyncViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val address = remember { TextFieldState() }
    val websiteCode = rememberPasswordInput()
    val pairingCode = rememberPasswordInput()
    val joinPassword = rememberPasswordInput()
    val keyPassword = rememberPasswordInput()
    val leavePassword = rememberPasswordInput()
    var kitReadable by remember { mutableStateOf(false) }
    var kitSaved by remember { mutableStateOf(false) }
    var kitSaveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.stage) {
        when (model.stage) {
            is SyncStage.Joined, is SyncStage.NotLinked, is SyncStage.Problem, is SyncStage.Loading -> {
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
                leavePassword.clear()
            }
            is SyncStage.LinkedNotJoined -> {
                websiteCode.clear()
                keyPassword.clear()
                leavePassword.clear()
            }
            is SyncStage.NeedsNewKey -> {
                pairingCode.clear()
                joinPassword.clear()
                leavePassword.clear()
            }
            is SyncStage.Conflict -> {
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
                leavePassword.clear()
            }
            is SyncStage.ShowKit -> {
                websiteCode.clear()
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
                leavePassword.clear()
                kitReadable = false
                kitSaved = false
                kitSaveError = null
            }
            is SyncStage.Leave -> {
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
            }
            is SyncStage.Unlink -> {
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
                leavePassword.clear()
            }
            is SyncStage.Backups -> {
                pairingCode.clear()
                joinPassword.clear()
                keyPassword.clear()
                leavePassword.clear()
            }
        }
    }

    val kitSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(KitFile.MIME_TYPE),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val kit = (model.stage as? SyncStage.ShowKit)?.kit ?: return@rememberLauncherForActivityResult
        try {
            val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
            stream.use { it.write(KitFile.bytes(kit)) }
            kitSaved = true
            kitSaveError = null
        } catch (_: Exception) {
            kitSaveError = SyncCopy.SAVE_FAILED
        }
    }

    val back = {
        if (model.stage !is SyncStage.ShowKit) {
            if (!model.back()) {
                model.leave()
                onClose()
            }
        }
    }
    BackHandler(onBack = back)

    SyncScreen(
        ui = SyncUi(
            stage = (model.stage as? SyncStage.ShowKit)?.let {
                it.copy(error = kitSaveError ?: it.error)
            } ?: model.stage,
            kitReadable = kitReadable,
            kitSaved = kitSaved,
        ),
        actions = SyncActions(
            onBack = back,
            onSelectServer = model::selectServer,
            onCheckServer = { model.inspectServer(address.text.toString()) },
            onLinkOfficial = { model.linkOfficial(websiteCode.consume()) },
            onLinkSelfHosted = { model.linkCustomServer(websiteCode.consume()) },
            onJoin = { model.join(pairingCode.consume(), joinPassword.consume()) },
            onCancelJoin = model::cancelJoin,
            onSyncNow = model::syncNow,
            onShowBackups = model::openBackups,
            onRequestLeave = model::requestLeave,
            onStopJoining = model::requestStopJoining,
            onRequestUnlink = model::requestUnlink,
            onRetry = model::retry,
            onReset = model::requestUnlink,
            onConfirmLeave = { if (!leavePassword.isEmpty) model.leave(leavePassword.consume()) },
            onConfirmUnlink = model::unlink,
            onTakeKey = { if (!keyPassword.isEmpty) model.takeNewKey(keyPassword.consume()) },
            onToggleKitReadable = { kitReadable = !kitReadable },
            onSaveKit = { kitSaver.launch(KitFile.NAME) },
            onContinueKit = model::continueAfterKit,
            onKeepThisPhone = { model.resolveConflict(SyncConflictChoice.THIS_DEVICE) },
            onKeepOtherDevice = { model.resolveConflict(SyncConflictChoice.OTHER_DEVICE) },
            onReloadConflict = model::loadConflictDetails,
            onRestore = model::requestRestore,
            onConfirmRestore = model::confirmRestore,
            onCancelRestore = model::cancelRestore,
        ),
        address = address,
        websiteCode = websiteCode,
        pairingCode = pairingCode,
        joinPassword = joinPassword,
        keyPassword = keyPassword,
        leavePassword = leavePassword,
    )
}
