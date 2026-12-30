package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import app.usesesame.android.vault.displayNameOf
import app.usesesame.android.vault.readBackup
import app.usesesame.android.vault.writeBackup
import java.time.LocalDate

@Composable
fun BackupsRoute(model: BackupsViewModel, onSelect: (Destination) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val password = rememberPasswordInput()
    LaunchedEffect(model) { model.open() }
    val leave: (Destination) -> Unit = {
        model.leave()
        onSelect(it)
    }
    val close = { leave(Destination.Vault) }
    BackHandler { if (!model.back()) close() }
    val saver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(BACKUP_MIME_TYPE),
    ) { uri ->
        if (uri != null) model.saveBackup { bytes -> writeBackup(resolver, uri, bytes) }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            model.chooseBackup(
                PickedExport(
                    name = { displayNameOf(resolver, uri) },
                    read = { readBackup(resolver, uri) },
                ),
            )
        }
    }
    BackupsScreen(
        ui = BackupsUi(
            stage = model.stage,
            status = model.status,
            safetyCopies = model.safetyCopies,
            error = model.error,
            notice = model.notice,
            passwordError = model.passwordError,
            saving = model.saving,
            deleteCandidate = model.deleteCandidate,
            deleting = model.deleting,
        ),
        password = password,
        actions = BackupsActions(
            onBack = { if (!model.back()) close() },
            onCreate = { saver.launch(BackupCopy.suggestedName(LocalDate.now())) },
            onChooseBackup = { picker.launch(arrayOf("*/*")) },
            onCheck = { if (!password.isEmpty) model.check(password.consume()) },
            onReplace = model::replace,
            onCancel = model::cancelReview,
            onRestore = model::restoreSafetyCopy,
            onRequestDelete = model::requestDelete,
            onConfirmDelete = model::confirmDelete,
            onKeep = model::keepSafetyCopy,
        ),
        onSelect = leave,
    )
}

private const val BACKUP_MIME_TYPE = "application/octet-stream"
