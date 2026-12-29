package app.usesesame.android.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import uniffi.sesame_mobile.SyncConflictBackup

class SyncUi(
    val stage: SyncStage,
    val kitReadable: Boolean,
    val kitSaved: Boolean,
)

class SyncActions(
    val onBack: () -> Unit,
    val onSelectServer: (SyncServerChoice) -> Unit,
    val onCheckServer: () -> Unit,
    val onLinkOfficial: () -> Unit,
    val onLinkSelfHosted: () -> Unit,
    val onJoin: () -> Unit,
    val onCancelJoin: () -> Unit,
    val onSyncNow: () -> Unit,
    val onShowBackups: () -> Unit,
    val onRequestLeave: () -> Unit,
    val onStopJoining: () -> Unit,
    val onRequestUnlink: () -> Unit,
    val onRetry: () -> Unit,
    val onReset: () -> Unit,
    val onConfirmLeave: () -> Unit,
    val onConfirmUnlink: () -> Unit,
    val onTakeKey: () -> Unit,
    val onToggleKitReadable: () -> Unit,
    val onSaveKit: () -> Unit,
    val onContinueKit: () -> Unit,
    val onKeepThisPhone: () -> Unit,
    val onKeepOtherDevice: () -> Unit,
    val onReloadConflict: () -> Unit,
    val onRestore: (SyncConflictBackup) -> Unit,
    val onConfirmRestore: () -> Unit,
    val onCancelRestore: () -> Unit,
)

@Composable
fun SyncScreen(
    ui: SyncUi,
    actions: SyncActions,
    address: TextFieldState,
    websiteCode: PasswordInput,
    pairingCode: PasswordInput,
    joinPassword: PasswordInput,
    keyPassword: PasswordInput,
    leavePassword: PasswordInput,
) {
    when (val stage = ui.stage) {
        SyncStage.Loading -> SyncLoading(actions)
        is SyncStage.NotLinked -> SyncNotLinked(
            stage = stage,
            actions = actions,
            address = address,
            websiteCode = websiteCode,
        )
        is SyncStage.LinkedNotJoined -> if (stage.waiting) {
            SyncWaiting(actions)
        } else {
            SyncLinked(
                stage = stage,
                actions = actions,
                pairingCode = pairingCode,
                masterPassword = joinPassword,
            )
        }
        is SyncStage.Joined -> SyncJoined(stage, actions)
        is SyncStage.Conflict -> SyncConflict(stage, actions)
        is SyncStage.NeedsNewKey -> SyncNeedsNewKey(stage, actions, keyPassword)
        is SyncStage.ShowKit -> KitPage(
            title = SyncCopy.KIT_TITLE,
            body = SyncCopy.KIT_BODY,
            kit = stage.kit,
            readable = ui.kitReadable,
            saved = ui.kitSaved,
            error = stage.error,
            onToggleReadable = actions.onToggleKitReadable,
            onSave = actions.onSaveKit,
            onContinue = actions.onContinueKit,
        )
        is SyncStage.Backups -> SyncBackups(stage, actions)
        is SyncStage.Leave -> SyncLeave(stage, actions, leavePassword)
        is SyncStage.Unlink -> SyncUnlink(stage, actions)
        is SyncStage.Problem -> SyncProblem(stage, actions)
    }
}

@Composable
private fun SyncLoading(actions: SyncActions) {
    PageScreen(header = { PageHeader(SyncCopy.TITLE, onBack = actions.onBack) }) {
        MetaText(SyncCopy.LOADING)
    }
}

@Composable
private fun SyncNotLinked(
    stage: SyncStage.NotLinked,
    actions: SyncActions,
    address: TextFieldState,
    websiteCode: PasswordInput,
) {
    val busy = stage.checking || stage.linking
    PageScreen(
        header = { PageHeader(SyncCopy.TITLE, onBack = if (busy) null else actions.onBack) },
        bottom = {
            ButtonStack {
                when {
                    stage.choice == SyncServerChoice.Official -> PrimaryButton(
                        text = if (stage.linking) SyncCopy.LINKING else SyncCopy.LINK_ACCOUNT,
                        onClick = actions.onLinkOfficial,
                        enabled = !busy && !websiteCode.isEmpty,
                    )
                    stage.inspection == null -> PrimaryButton(
                        text = if (stage.checking) SyncCopy.CHECKING_SERVER else SyncCopy.CHECK_SERVER,
                        onClick = actions.onCheckServer,
                        enabled = !busy && address.text.isNotBlank(),
                    )
                    else -> PrimaryButton(
                        text = if (stage.linking) SyncCopy.LINKING_SERVER else SyncCopy.LINK_SERVER,
                        onClick = actions.onLinkSelfHosted,
                        enabled = !busy && (!websiteCode.isEmpty || stage.inspection.codeInLink),
                    )
                }
            }
        },
    ) {
        BodyText(SyncCopy.INTRO)
        Spacer(Modifier.height(Spacing.s5))
        SectionLabel(SyncCopy.CHOOSE_SERVER)
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
            modifier = Modifier.horizontalScroll(rememberScrollState()),
        ) {
            ChoiceChip(
                label = SyncCopy.OFFICIAL,
                selected = stage.choice == SyncServerChoice.Official,
            ) { actions.onSelectServer(SyncServerChoice.Official) }
            ChoiceChip(
                label = SyncCopy.SELF_HOSTED,
                selected = stage.choice == SyncServerChoice.SelfHosted,
            ) { actions.onSelectServer(SyncServerChoice.SelfHosted) }
        }
        Spacer(Modifier.height(Spacing.s4))
        if (stage.choice == SyncServerChoice.SelfHosted) {
            FilterField(address, SyncCopy.ADDRESS)
            MetaText(SyncCopy.ADDRESS_HINT, Modifier.padding(top = Spacing.s2))
            Spacer(Modifier.height(Spacing.s4))
            val inspection = stage.inspection
            if (inspection != null) {
                MetaText("${SyncCopy.CHECKED_SERVER} ${inspection.address}", Modifier.padding(top = Spacing.s2))
                Spacer(Modifier.height(Spacing.s3))
                ServerDetails(inspection.name, inspection.fingerprint)
                Spacer(Modifier.height(Spacing.s4))
                TextAction(SyncCopy.CHECK_SERVER, actions.onCheckServer, enabled = !busy)
                Spacer(Modifier.height(Spacing.s3))
                PasswordField(
                    input = websiteCode,
                    label = SyncCopy.WEBSITE_CODE,
                    enabled = !busy,
                    autoFocus = false,
                )
                MetaText(SyncCopy.CUSTOM_CODE_HINT, Modifier.padding(top = Spacing.s2))
                if (inspection.codeInLink) {
                    MetaText(SyncCopy.CODE_IN_LINK_HINT, Modifier.padding(top = Spacing.s2))
                }
            } else {
                MetaText(SyncCopy.CUSTOM_LINK_BODY)
            }
        } else {
            BodyText(SyncCopy.OFFICIAL_LINK_BODY)
            Spacer(Modifier.height(Spacing.s4))
            PasswordField(
                input = websiteCode,
                label = SyncCopy.WEBSITE_CODE,
                enabled = !busy,
                autoFocus = false,
            )
        }
        ErrorText(stage.error, Modifier.padding(top = Spacing.s3))
    }
}

@Composable
private fun ServerDetails(name: String, fingerprint: String) {
    SectionLabel(SyncCopy.SERVER_NAME)
    BodyText(name, Modifier.padding(top = Spacing.s1))
    Spacer(Modifier.height(Spacing.s3))
    MetaText(SyncCopy.FINGERPRINT)
    Text(
        text = SyncCopy.groupFingerprint(fingerprint),
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code),
        color = SesameTheme.colors.text,
        modifier = Modifier.padding(top = 2.dp),
    )
    MetaText(SyncCopy.FINGERPRINT_HINT, Modifier.padding(top = Spacing.s2))
    Spacer(Modifier.height(Spacing.s3))
}

@Composable
private fun SyncLinked(
    stage: SyncStage.LinkedNotJoined,
    actions: SyncActions,
    pairingCode: PasswordInput,
    masterPassword: PasswordInput,
) {
    PageScreen(
        header = { PageHeader(SyncCopy.LINKED_TITLE, onBack = actions.onBack) },
        bottom = {
            ErrorText(stage.error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                PrimaryButton(
                    text = SyncCopy.JOIN,
                    onClick = actions.onJoin,
                    enabled = !pairingCode.isEmpty && !masterPassword.isEmpty,
                )
            }
        },
    ) {
        BodyText(SyncCopy.LINKED_BODY)
        stage.replaceWarning?.let {
            Spacer(Modifier.height(Spacing.s3))
            BodyText(it)
        }
        Spacer(Modifier.height(Spacing.s5))
        PasswordField(
            input = pairingCode,
            label = SyncCopy.PAIRING_CODE,
            autoFocus = false,
        )
        MetaText(SyncCopy.PAIRING_HINT, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = masterPassword,
            label = SyncCopy.MASTER_PASSWORD,
            autoFocus = false,
            onSubmit = {
                if (!pairingCode.isEmpty && !masterPassword.isEmpty) actions.onJoin()
            },
        )
        MetaText(SyncCopy.MASTER_PASSWORD_HINT, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s3))
    }
}

@Composable
private fun SyncWaiting(actions: SyncActions) {
    PageScreen(header = { PageHeader(SyncCopy.WAITING_TITLE) }) {
        BodyText(SyncCopy.WAITING_BODY)
        Spacer(Modifier.height(Spacing.s5))
        LinearProgressIndicator(
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = SesameTheme.colors.accentLink,
            trackColor = SesameTheme.colors.borderSoft,
        )
        Spacer(Modifier.height(Spacing.s2))
        MetaText(SyncCopy.WAITING_NOTE, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Spacer(Modifier.height(Spacing.s5))
        SecondaryButton(SyncCopy.CANCEL, actions.onCancelJoin)
    }
}

@Composable
private fun SyncJoined(stage: SyncStage.Joined, actions: SyncActions) {
    val run = stage.run
    PageScreen(header = { PageHeader(SyncCopy.TITLE, onBack = if (stage.busy) null else actions.onBack) }) {
        ErrorText(stage.error, Modifier.padding(bottom = Spacing.s2))
        stage.notice?.let {
            BodyText(it, Modifier.padding(bottom = Spacing.s2).semantics { liveRegion = LiveRegionMode.Polite })
        }
        BodyText(SyncCopy.JOINED_BODY)
        Spacer(Modifier.height(Spacing.s4))
        MetaText(SyncCopy.SERVER)
        BodyText(
            if (stage.overview.official) {
                SyncCopy.OFFICIAL
            } else {
                stage.overview.serverName ?: stage.overview.serverAddress ?: SyncCopy.SELF_HOSTED
            },
            Modifier.padding(top = 2.dp),
        )
        Spacer(Modifier.height(Spacing.s3))
        MetaText(SyncCopy.LAST_CHECK)
        BodyText(SyncCopy.lastCheck(run?.lastConfirmedAt), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(Spacing.s3))
        MetaText(SyncCopy.PEER_CONFIRMED)
        BodyText(SyncCopy.peerConfirmed(run?.peerConfirmedAt), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(Spacing.s3))
        MetaText(SyncCopy.DEVICES)
        BodyText(SyncCopy.deviceCount(run?.deviceCount ?: 0), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(Spacing.s5))
        PrimaryButton(
            text = if (stage.busy) SyncCopy.SYNCING else SyncCopy.SYNC_NOW,
            onClick = actions.onSyncNow,
            enabled = !stage.busy,
        )
        Spacer(Modifier.height(Spacing.s4))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        Spacer(Modifier.height(Spacing.s2))
        TextAction(SyncCopy.SHOW_BACKUPS, actions.onShowBackups, enabled = !stage.busy)
        TextAction(SyncCopy.LEAVE, actions.onRequestLeave, enabled = !stage.busy, destructive = true)
        MetaText(SyncCopy.LEAVE_BODY, Modifier.padding(bottom = Spacing.s2))
        TextAction(SyncCopy.UNLINK, actions.onRequestUnlink, enabled = !stage.busy, destructive = true)
        MetaText(SyncCopy.UNLINK_BODY)
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncConflict(stage: SyncStage.Conflict, actions: SyncActions) {
    PageScreen(
        header = { PageHeader(SyncCopy.CONFLICT_TITLE, onBack = if (stage.resolving) null else actions.onBack) },
        bottom = {
            ErrorText(stage.error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                SecondaryButton(
                    SyncCopy.KEEP_THIS,
                    actions.onKeepThisPhone,
                    enabled = !stage.resolving && stage.details != null,
                )
                SecondaryButton(
                    SyncCopy.KEEP_OTHER,
                    actions.onKeepOtherDevice,
                    enabled = !stage.resolving && stage.details != null,
                )
            }
        },
    ) {
        BodyText(SyncCopy.CONFLICT_BODY)
        Spacer(Modifier.height(Spacing.s4))
        val details = stage.details
        if (details == null) {
            MetaText(SyncCopy.LOADING, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            if (stage.error != null) {
                TextAction(SyncCopy.TRY_AGAIN, actions.onReloadConflict)
            }
        } else {
            SectionLabel(SyncCopy.THIS_PHONE)
            BodyText(SyncCopy.conflictSide(details.thisDevice), Modifier.padding(top = Spacing.s1))
            Spacer(Modifier.height(Spacing.s4))
            SectionLabel(SyncCopy.OTHER_DEVICE)
            BodyText(SyncCopy.conflictSide(details.otherDevice), Modifier.padding(top = Spacing.s1))
        }
        Spacer(Modifier.height(Spacing.s4))
        MetaText(SyncCopy.CONFLICT_BACKUPS_SAVED)
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncNeedsNewKey(stage: SyncStage.NeedsNewKey, actions: SyncActions, password: PasswordInput) {
    PageScreen(
        header = {
            PageHeader(
                if (stage.unfinished) SyncCopy.KEY_UNFINISHED_TITLE else SyncCopy.KEY_TITLE,
                onBack = if (stage.working) null else actions.onBack,
            )
        },
        bottom = {
            ButtonStack {
                PrimaryButton(
                    text = if (stage.working) SyncCopy.TAKING_KEY else SyncCopy.TAKE_KEY,
                    onClick = actions.onTakeKey,
                    enabled = !stage.working && !password.isEmpty,
                )
            }
        },
    ) {
        BodyText(if (stage.unfinished) SyncCopy.KEY_UNFINISHED_BODY else SyncCopy.KEY_BODY)
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = password,
            label = SyncCopy.MASTER_PASSWORD,
            enabled = !stage.working,
            onSubmit = actions.onTakeKey,
        )
        MetaText(SyncCopy.NEW_KEY_PASSWORD_HINT, Modifier.padding(top = Spacing.s2))
        ErrorText(stage.passwordError, Modifier.padding(top = Spacing.s3))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncBackups(stage: SyncStage.Backups, actions: SyncActions) {
    val confirming = stage.confirming
    if (confirming != null) {
        ConfirmFrame(
            title = SyncCopy.RESTORE_CONFIRM,
            body = SyncCopy.RESTORE_BODY,
            error = stage.error,
        ) {
            PrimaryButton(
                SyncCopy.RESTORE_CONFIRM,
                actions.onConfirmRestore,
                enabled = !stage.restoring,
            )
            SecondaryButton(
                SyncCopy.RESTORE_CANCEL,
                actions.onCancelRestore,
                enabled = !stage.restoring,
            )
        }
        return
    }
    PageScreen(header = { PageHeader(SyncCopy.BACKUPS_TITLE, onBack = actions.onBack) }) {
        BodyText(SyncCopy.BACKUPS_BODY)
        ErrorText(stage.error, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s3))
        when {
            stage.loading || stage.backups == null -> MetaText(SyncCopy.LOADING)
            stage.backups.isEmpty() -> MetaText(SyncCopy.NO_BACKUPS)
            else -> stage.backups.forEach { backup ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = SyncCopy.backupTitle(backup),
                        style = MaterialTheme.typography.titleSmall,
                        color = SesameTheme.colors.text,
                        modifier = Modifier.padding(top = Spacing.s3),
                    )
                    MetaText(SyncCopy.backupDetail(backup), Modifier.padding(top = 2.dp))
                    if (backup.readable) {
                        TextAction(SyncCopy.RESTORE, { actions.onRestore(backup) }, enabled = !stage.restoring)
                    } else {
                        Spacer(Modifier.height(Spacing.s3))
                    }
                }
                HorizontalDivider(color = SesameTheme.colors.borderSoft)
            }
        }
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncLeave(stage: SyncStage.Leave, actions: SyncActions, password: PasswordInput) {
    PageScreen(
        header = {
            PageHeader(
                if (stage.stopJoining) SyncCopy.STOP_JOINING else SyncCopy.LEAVE_TITLE,
                onBack = if (stage.working) null else actions.onBack,
            )
        },
        bottom = {
            ButtonStack {
                PrimaryButton(
                    text = when {
                        stage.stopJoining && stage.working -> SyncCopy.STOPPING_JOIN
                        stage.stopJoining -> SyncCopy.STOP_JOINING
                        stage.working -> SyncCopy.LEAVING
                        else -> SyncCopy.LEAVE
                    },
                    onClick = actions.onConfirmLeave,
                    enabled = !stage.working && !password.isEmpty,
                )
            }
        },
    ) {
        if (stage.stopJoining) {
            BodyText(SyncCopy.STOP_JOINING_BODY)
        } else {
            BodyText(SyncCopy.LEAVE_BODY)
            Spacer(Modifier.height(Spacing.s3))
            BodyText(SyncCopy.LEAVE_CONFIRM_BODY)
        }
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = password,
            label = SyncCopy.MASTER_PASSWORD,
            enabled = !stage.working,
            onSubmit = actions.onConfirmLeave,
        )
        ErrorText(stage.error, Modifier.padding(top = Spacing.s3))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncUnlink(stage: SyncStage.Unlink, actions: SyncActions) {
    PageScreen(
        header = { PageHeader(SyncCopy.UNLINK_TITLE, onBack = if (stage.working) null else actions.onBack) },
        bottom = {
            ButtonStack {
                PrimaryButton(
                    text = if (stage.working) SyncCopy.UNLINKING else SyncCopy.UNLINK,
                    onClick = actions.onConfirmUnlink,
                    enabled = !stage.working,
                )
            }
        },
    ) {
        BodyText(SyncCopy.UNLINK_BODY)
        ErrorText(stage.error, Modifier.padding(top = Spacing.s3))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun SyncProblem(stage: SyncStage.Problem, actions: SyncActions) {
    PageScreen(
        header = { PageHeader(SyncCopy.problemTitle(stage.kind), onBack = actions.onBack) },
        bottom = {
            PrimaryButton(
                text = SyncCopy.problemAction(stage.kind),
                onClick = when (SyncCopy.problemAction(stage.kind)) {
                    SyncCopy.RESET_SYNC -> actions.onReset
                    SyncCopy.STOP_JOINING -> actions.onStopJoining
                    else -> actions.onRetry
                },
            )
        },
    ) {
        BodyText(SyncCopy.problemBody(stage.kind))
        stage.detail?.let {
            Spacer(Modifier.height(Spacing.s2))
            MetaText(it)
        }
        if (stage.kind == SyncProblemKind.Internal || stage.kind == SyncProblemKind.LinkEnded) {
            Spacer(Modifier.height(Spacing.s2))
            TextAction(SyncCopy.UNLINK, actions.onReset, destructive = true)
        }
        Spacer(Modifier.height(Spacing.s4))
    }
}
