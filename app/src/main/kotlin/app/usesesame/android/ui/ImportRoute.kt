package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import app.usesesame.android.vault.displayNameOf
import app.usesesame.android.vault.readExport

@Composable
fun ImportRoute(model: ImportViewModel, onClose: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val activity = LocalActivity.current
    val password = rememberPasswordInput()
    LaunchedEffect(model) { model.open() }
    LifecycleStartEffect(model) {
        onStopOrDispose {
            password.clear()
            if (activity?.isChangingConfigurations != true) model.onLeft()
        }
    }
    LaunchedEffect(model.stage) { if (model.stage !is ImportStage.Password) password.clear() }
    val close = {
        if (model.leave()) onClose()
    }
    BackHandler(onBack = close)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            model.chooseFile(
                PickedExport(
                    name = { displayNameOf(resolver, uri) },
                    read = { stopped -> readExport(resolver, uri, stopped) },
                ),
            )
        }
    }
    ImportScreen(
        ui = ImportUi(
            stage = model.stage,
            formats = model.formats,
            selectedId = model.selectedId,
            skipExactDuplicates = model.skipExactDuplicates,
            error = model.error,
        ),
        password = password,
        actions = ImportActions(
            onBack = close,
            onSelectFormat = model::selectFormat,
            onChooseFile = { picker.launch(pickerTypes(model.selected?.extension.orEmpty())) },
            onOpenDatabase = { model.openDatabase(password.consume()) },
            onSkipDuplicates = model::chooseSkipExactDuplicates,
            onConfirm = model::confirm,
            onChooseAnother = model::chooseAnother,
            onDone = close,
        ),
    )
}
