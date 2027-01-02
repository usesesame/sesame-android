package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.usesesame.android.pclink.PcLinkLoad

@Composable
fun PcLinkRoute(
    model: PcLinkViewModel,
    onClose: () -> Unit,
    firstImport: Boolean,
) {
    val pairingCode = rememberPasswordInput()
    val candidatePassword = rememberPasswordInput()
    val host = remember { TextFieldState() }
    val port = remember { TextFieldState() }
    val pin = remember { TextFieldState() }
    val label = remember { TextFieldState(PcLinkCopy.PHONE_NAME_DEFAULT) }

    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.stage) {
        when (val stage = model.stage) {
            is PcLinkStage.Endpoint -> {
                host.setTextAndPlaceCursorAtEnd(stage.host)
                port.setTextAndPlaceCursorAtEnd(stage.port)
                pin.setTextAndPlaceCursorAtEnd(stage.pin)
                if (!stage.linked) label.setTextAndPlaceCursorAtEnd(PcLinkCopy.PHONE_NAME_DEFAULT)
            }
            is PcLinkStage.Waiting -> pairingCode.clear()
            is PcLinkStage.CandidatePassword -> {
                pairingCode.clear()
                candidatePassword.clear()
            }
            is PcLinkStage.Review -> candidatePassword.clear()
            else -> Unit
        }
    }

    val back = {
        if (!model.back()) {
            model.leave()
            onClose()
        }
    }
    BackHandler(onBack = back)

    PcLinkScreen(
        ui = PcLinkUi(
            link = model.link,
            stage = model.stage,
            discovered = model.discovered,
            discoveryBusy = model.discoveryBusy,
            error = model.error,
            notice = model.notice,
            passwordError = model.passwordError,
            pairingOffered = model.pairingOffered,
        ),
        actions = PcLinkActions(
            onBack = back,
            onDiscover = model::discover,
            onChooseDiscovered = model::chooseDiscovered,
            onManualAddress = { model.enterAddress() },
            onChangeAddress = { (model.link as? PcLinkLoad.Linked)?.record?.let(model::enterAddress) },
            onPair = {
                model.startPairing(
                    host = host.text.toString(),
                    port = port.text.toString(),
                    pin = pin.text.toString(),
                    label = label.text.toString(),
                    code = pairingCode.consume(),
                )
            },
            onUseAddress = { model.updateEndpoint(host.text.toString(), port.text.toString()) },
            onCancelPairing = model::cancelPairing,
            onRetryCommit = model::retryCommit,
            onDiscardPending = model::discardPending,
            onGetLatest = model::getLatest,
            onCancelRetrieval = model::cancelRetrieval,
            onCheck = { if (!candidatePassword.isEmpty) model.checkCandidate(candidatePassword.consume()) },
            onReplace = model::replaceCandidate,
            onForget = { model.forget(remote = false) },
            onRevokeAndForget = { model.forget(remote = true) },
            onForgetBroken = model::forgetBroken,
        ),
        pairingCode = pairingCode,
        candidatePassword = candidatePassword,
        host = host,
        port = port,
        pin = pin,
        label = label,
        firstImport = firstImport,
    )
}
