package app.usesesame.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.pclink.PcDiscoveredPc
import app.usesesame.android.pclink.PcLinkLoad
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.BackupInspection

class PcLinkUi(
    val link: PcLinkLoad?,
    val stage: PcLinkStage,
    val discovered: List<PcDiscoveredPc>,
    val discoveryBusy: Boolean,
    val error: String?,
    val notice: String?,
    val passwordError: String?,
    val pairingOffered: Boolean,
)

class PcLinkActions(
    val onBack: () -> Unit,
    val onDiscover: () -> Unit,
    val onChooseDiscovered: (PcDiscoveredPc) -> Unit,
    val onManualAddress: () -> Unit,
    val onChangeAddress: () -> Unit,
    val onPair: () -> Unit,
    val onUseAddress: () -> Unit,
    val onCancelPairing: () -> Unit,
    val onRetryCommit: () -> Unit,
    val onDiscardPending: () -> Unit,
    val onGetLatest: () -> Unit,
    val onCancelRetrieval: () -> Unit,
    val onCheck: () -> Unit,
    val onReplace: () -> Unit,
    val onForget: () -> Unit,
    val onRevokeAndForget: () -> Unit,
    val onForgetBroken: () -> Unit,
)

@Composable
fun PcLinkScreen(
    ui: PcLinkUi,
    actions: PcLinkActions,
    pairingCode: PasswordInput,
    candidatePassword: PasswordInput,
    host: TextFieldState,
    port: TextFieldState,
    pin: TextFieldState,
    label: TextFieldState,
    firstImport: Boolean,
) {
    when (val stage = ui.stage) {
        PcLinkStage.Loading -> PcLinkLoading(actions)
        PcLinkStage.Overview -> PcOverview(ui, actions)
        is PcLinkStage.Endpoint -> PcEndpoint(
            ui = ui,
            stage = stage,
            actions = actions,
            pairingCode = pairingCode,
            host = host,
            port = port,
            pin = pin,
            label = label,
        )
        is PcLinkStage.Waiting -> PcWaiting(ui, stage, actions)
        is PcLinkStage.PendingCommit -> PcPending(ui, stage, actions)
        PcLinkStage.Retrieving -> PcRetrieving(ui, actions)
        is PcLinkStage.CandidatePassword -> PcCandidatePassword(
            ui = ui,
            stage = stage,
            password = candidatePassword,
            actions = actions,
            firstImport = firstImport,
        )
        is PcLinkStage.Review -> PcReview(ui, stage, actions)
    }
}

@Composable
private fun PcLinkLoading(actions: PcLinkActions) {
    PageScreen(header = { PageHeader(PcLinkCopy.TITLE, onBack = actions.onBack) }) {
        MetaText(PcLinkCopy.LOADING)
    }
}

@Composable
private fun PcOverview(ui: PcLinkUi, actions: PcLinkActions) {
    val loaded = ui.link
    PageScreen(header = { PageHeader(PcLinkCopy.TITLE, onBack = actions.onBack) }) {
        ErrorText(ui.error, Modifier.padding(top = Spacing.s2))
        ui.notice?.let {
            BodyText(it, Modifier.padding(top = Spacing.s2).semantics { liveRegion = LiveRegionMode.Polite })
        }
        when (loaded) {
            null, PcLinkLoad.None -> when {
                ui.pairingOffered -> NotLinked(ui, actions)
                ui.notice == null -> BodyText(PcLinkCopy.NOT_LINKED, Modifier.padding(top = Spacing.s2))
            }
            is PcLinkLoad.Linked -> if (loaded.record.active) {
                Linked(loaded, ui, actions)
            } else {
                PendingSummary(loaded, ui, actions)
            }
            is PcLinkLoad.Broken -> Broken(loaded, ui, actions)
        }
    }
}

@Composable
private fun NotLinked(ui: PcLinkUi, actions: PcLinkActions) {
    Spacer(Modifier.height(Spacing.s3))
    BodyText(PcLinkCopy.INTRO)
    Spacer(Modifier.height(Spacing.s4))
    PrimaryButton(
        text = if (ui.discoveryBusy) PcLinkCopy.FINDING else PcLinkCopy.FIND_PC,
        onClick = actions.onDiscover,
        enabled = !ui.discoveryBusy,
    )
    Spacer(Modifier.height(Spacing.s2))
    SecondaryButton(PcLinkCopy.ENTER_ADDRESS, actions.onManualAddress, enabled = !ui.discoveryBusy)
    val pairingReady = ui.discovered.filter { it.pairingPort != null }
    if (pairingReady.isNotEmpty()) {
        Spacer(Modifier.height(Spacing.s5))
        SectionLabel(PcLinkCopy.SELECT_PC)
        pairingReady.forEach { pc ->
            DiscoveredRow(pc, actions.onChooseDiscovered)
        }
    }
}

@Composable
private fun DiscoveredRow(pc: PcDiscoveredPc, onChoose: (PcDiscoveredPc) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onChoose(pc) }
            .padding(vertical = Spacing.s3),
    ) {
        Text(
            text = pc.serviceName,
            style = MaterialTheme.typography.titleSmall,
            color = SesameTheme.colors.text,
        )
        MetaText("${pc.endpoint.host}:${pc.endpoint.port}")
        FingerprintText(pc.desktopPin)
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
}

@Composable
private fun FingerprintText(value: String, modifier: Modifier = Modifier) {
    Text(
        text = PcLinkCopy.groupFingerprint(value),
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code),
        color = SesameTheme.colors.text,
        modifier = modifier,
    )
}

@Composable
private fun Linked(loaded: PcLinkLoad.Linked, ui: PcLinkUi, actions: PcLinkActions) {
    val record = loaded.record
    Spacer(Modifier.height(Spacing.s3))
    BodyText(PcLinkCopy.LINKED_BODY)
    Spacer(Modifier.height(Spacing.s5))
    SectionLabel(PcLinkCopy.LINKED_TITLE)
    BodyText(PcLinkCopy.linked(record.vaultName), Modifier.padding(top = Spacing.s1))
    Spacer(Modifier.height(Spacing.s3))
    MetaText(PcLinkCopy.DESKTOP_FINGERPRINT)
    FingerprintText(record.desktopPin, Modifier.padding(top = 2.dp))
    Spacer(Modifier.height(Spacing.s3))
    MetaText(PcLinkCopy.LAST_RETRIEVED)
    BodyText(PcLinkCopy.lastRetrieved(record.lastRetrievedAt), Modifier.padding(top = 2.dp))
    Spacer(Modifier.height(Spacing.s5))
    PrimaryButton(PcLinkCopy.GET_LATEST, actions.onGetLatest)
    Spacer(Modifier.height(Spacing.s2))
    SecondaryButton(PcLinkCopy.CHANGE_ADDRESS, actions.onChangeAddress)
    Spacer(Modifier.height(Spacing.s4))
    TextAction(PcLinkCopy.FORGET, actions.onForget, Modifier.offset(x = -Spacing.s3), destructive = true)
    MetaText(PcLinkCopy.FORGET_BODY, Modifier.padding(bottom = Spacing.s2))
    TextAction(PcLinkCopy.REVOKE_AND_FORGET, actions.onRevokeAndForget, Modifier.offset(x = -Spacing.s3), destructive = true)
    MetaText(PcLinkCopy.REVOKE_BODY)
}

@Composable
private fun PendingSummary(loaded: PcLinkLoad.Linked, ui: PcLinkUi, actions: PcLinkActions) {
    Spacer(Modifier.height(Spacing.s3))
    SectionLabel(PcLinkCopy.PENDING)
    if (ui.pairingOffered) BodyText(PcLinkCopy.PENDING_BODY, Modifier.padding(top = Spacing.s1))
    MetaText("${PcLinkCopy.LINKED_VAULT}: ${loaded.record.vaultName}")
    Spacer(Modifier.height(Spacing.s4))
    if (ui.pairingOffered) PrimaryButton(PcLinkCopy.FINISH_LINKING, actions.onRetryCommit)
    TextAction(PcLinkCopy.DISCARD_LINK, actions.onForget, Modifier.offset(x = -Spacing.s3), destructive = true)
}

@Composable
private fun Broken(loaded: PcLinkLoad.Broken, ui: PcLinkUi, actions: PcLinkActions) {
    Spacer(Modifier.height(Spacing.s3))
    SectionLabel(PcLinkCopy.BROKEN_TITLE)
    BodyText(PcLinkCopy.broken(loaded.reason), Modifier.padding(top = Spacing.s1))
    if (ui.pairingOffered) BodyText(PcLinkCopy.BROKEN_BODY, Modifier.padding(top = Spacing.s2))
    Spacer(Modifier.height(Spacing.s4))
    TextAction(PcLinkCopy.BROKEN_FORGET, actions.onForgetBroken, Modifier.offset(x = -Spacing.s3), destructive = true)
    if (ui.error != null) ErrorText(ui.error, Modifier.padding(top = Spacing.s2))
}

@Composable
private fun PcEndpoint(
    ui: PcLinkUi,
    stage: PcLinkStage.Endpoint,
    actions: PcLinkActions,
    pairingCode: PasswordInput,
    host: TextFieldState,
    port: TextFieldState,
    pin: TextFieldState,
    label: TextFieldState,
) {
    PageScreen(
        header = {
            PageHeader(
                if (stage.linked) PcLinkCopy.CHANGE_ADDRESS_TITLE else PcLinkCopy.ADDRESS_TITLE,
                onBack = actions.onBack,
            )
        },
        bottom = {
            ButtonStack {
                PrimaryButton(
                    if (stage.linked) PcLinkCopy.UPDATE_ADDRESS else PcLinkCopy.CONTINUE,
                    if (stage.linked) actions.onUseAddress else actions.onPair,
                )
                if (!stage.linked) TextAction(PcLinkCopy.CANCEL, actions.onBack, Modifier.fillMaxWidth())
            }
        },
    ) {
        BodyText(if (stage.linked) PcLinkCopy.CHANGE_ADDRESS_BODY else PcLinkCopy.ADDRESS_BODY)
        Spacer(Modifier.height(Spacing.s4))
        FilterField(host, PcLinkCopy.HOST)
        Spacer(Modifier.height(Spacing.s3))
        FilterField(port, PcLinkCopy.PORT)
        if (stage.linked || stage.fromDiscovery) {
            Spacer(Modifier.height(Spacing.s4))
            MetaText(PcLinkCopy.DESKTOP_FINGERPRINT)
            FingerprintText(stage.pin, Modifier.padding(top = 2.dp))
            MetaText(PcLinkCopy.DESKTOP_FINGERPRINT_HINT, Modifier.padding(top = Spacing.s2))
        } else {
            Spacer(Modifier.height(Spacing.s3))
            FilterField(pin, PcLinkCopy.DESKTOP_FINGERPRINT)
            MetaText(PcLinkCopy.DESKTOP_FINGERPRINT_HINT, Modifier.padding(top = Spacing.s2))
        }
        if (!stage.linked) {
            Spacer(Modifier.height(Spacing.s4))
            FilterField(label, PcLinkCopy.PHONE_NAME)
            Spacer(Modifier.height(Spacing.s3))
            PasswordField(
                input = pairingCode,
                label = PcLinkCopy.PAIRING_CODE,
                autoFocus = false,
                onSubmit = actions.onPair,
            )
            MetaText(PcLinkCopy.PAIRING_CODE_HINT, Modifier.padding(top = Spacing.s2))
        }
        ErrorText(ui.error, Modifier.padding(top = Spacing.s3))
    }
}

@Composable
private fun PcWaiting(ui: PcLinkUi, stage: PcLinkStage.Waiting, actions: PcLinkActions) {
    PageScreen(header = { PageHeader(PcLinkCopy.WAITING_TITLE) }) {
        BodyText(PcLinkCopy.WAITING_BODY)
        Spacer(Modifier.height(Spacing.s5))
        MetaText(PcLinkCopy.PHONE_FINGERPRINT)
        FingerprintText(stage.phoneFingerprint, Modifier.padding(top = 2.dp))
        MetaText(PcLinkCopy.PHONE_FINGERPRINT_HINT, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s4))
        MetaText("${PcLinkCopy.WAITING_EXPIRES} ${stage.secondsLeft} s.")
        ErrorText(ui.error, Modifier.padding(top = Spacing.s3))
        Spacer(Modifier.height(Spacing.s5))
        SecondaryButton(PcLinkCopy.CANCEL, actions.onCancelPairing)
    }
}

@Composable
private fun PcPending(ui: PcLinkUi, stage: PcLinkStage.PendingCommit, actions: PcLinkActions) {
    PageScreen(header = { PageHeader(PcLinkCopy.PENDING_TITLE, onBack = actions.onBack) }) {
        BodyText(PcLinkCopy.PENDING_BODY)
        Spacer(Modifier.height(Spacing.s3))
        MetaText("${PcLinkCopy.LINKED_VAULT}: ${stage.record.vaultName}")
        Spacer(Modifier.height(Spacing.s4))
        PrimaryButton(
            PcLinkCopy.FINISH_LINKING,
            actions.onRetryCommit,
            enabled = !stage.retrying,
        )
        TextAction(PcLinkCopy.DISCARD_LINK, actions.onDiscardPending, Modifier.offset(x = -Spacing.s3), destructive = true)
        ErrorText(ui.error, Modifier.padding(top = Spacing.s3))
    }
}

@Composable
private fun PcRetrieving(ui: PcLinkUi, actions: PcLinkActions) {
    PageScreen(header = { PageHeader(PcLinkCopy.GETTING_LATEST) }) {
        BodyText(PcLinkCopy.LINKED_BODY)
        Spacer(Modifier.height(Spacing.s4))
        SecondaryButton(PcLinkCopy.CANCEL, actions.onCancelRetrieval)
        ErrorText(ui.error, Modifier.padding(top = Spacing.s3))
    }
}

@Composable
private fun PcCandidatePassword(
    ui: PcLinkUi,
    stage: PcLinkStage.CandidatePassword,
    password: PasswordInput,
    actions: PcLinkActions,
    firstImport: Boolean,
) {
    val import = firstImport || stage.firstImport
    PasswordScreen(
        title = if (import) PcLinkCopy.SNAPSHOT_FIRST_TITLE else PcLinkCopy.SNAPSHOT_TITLE,
        body = PcLinkCopy.SNAPSHOT_BODY,
        actionLabel = if (import) {
            if (stage.checking) PcLinkCopy.IMPORTING else PcLinkCopy.IMPORT_FIRST
        } else {
            if (stage.checking) PcLinkCopy.CHECKING else PcLinkCopy.CHECK_SNAPSHOT
        },
        password = password,
        error = ui.passwordError ?: ui.error,
        busy = stage.checking,
        onAction = actions.onCheck,
        secondaryLabel = null,
        onSecondary = actions.onBack,
        onBack = if (stage.checking) null else actions.onBack,
        subtitle = null,
    )
}

@Composable
private fun PcReview(ui: PcLinkUi, stage: PcLinkStage.Review, actions: PcLinkActions) {
    val inspection: BackupInspection = stage.inspection
    PageScreen(
        header = {
            PageHeader(
                PcLinkCopy.REVIEW_TITLE,
                onBack = if (stage.replacing) null else actions.onBack,
            )
        },
        bottom = {
            ErrorText(ui.error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                PrimaryButton(
                    if (stage.replacing) PcLinkCopy.REPLACING else PcLinkCopy.REPLACE_CONFIRM,
                    actions.onReplace,
                    enabled = !stage.replacing,
                )
            }
        },
    ) {
        SectionLabel(BackupCopy.reviewHeading(inspection))
        MetaText(BackupCopy.reviewSummary(inspection), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(Spacing.s3))
        BodyText(PcLinkCopy.REVIEW_BODY)
        Spacer(Modifier.height(Spacing.s3))
        BodyText(
            BackupCopy.caseMessage(inspection),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!inspection.setupComplete) {
            Spacer(Modifier.height(Spacing.s3))
            BodyText(BackupCopy.SETUP_UNFINISHED)
        }
        Spacer(Modifier.height(Spacing.s3))
        MetaText(BackupCopy.AFTER_REPLACE)
        if (ui.notice != null) {
            Spacer(Modifier.height(Spacing.s2))
            MetaText(ui.notice)
        }
    }
}
