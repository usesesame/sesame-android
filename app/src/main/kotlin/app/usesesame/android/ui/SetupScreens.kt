package app.usesesame.android.ui

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import android.view.inputmethod.EditorInfo
import androidx.core.content.res.ResourcesCompat
import app.usesesame.android.R
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.TypeSize
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.VaultErrorKind

private const val KIT_LETTER_SPACING = 0.08f
private const val KIT_LINE_SPREAD = 1.5f

@Composable
fun KitDisplay(kit: ByteArray, readable: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colors = SesameTheme.colors
    val typeface = remember(context) { ResourcesCompat.getFont(context, R.font.spline_sans_mono) }
    val textSize = with(density) { TypeSize.heading.toPx() }
    val paint = remember(typeface, textSize, colors.text) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.typeface = typeface
            this.textSize = textSize
            letterSpacing = KIT_LETTER_SPACING
            fontVariationSettings = "'wght' ${Weights.BOLD}"
            color = colors.text.toArgb()
        }
    }
    val description = if (readable) Copy.kitSpelled(kit) else Copy.KIT_DESCRIPTION
    val metrics = paint.fontMetrics
    val lineHeight = (metrics.descent - metrics.ascent) * KIT_LINE_SPREAD
    val canvasHeight = with(density) { (lineHeight * KIT_GROUPS).toDp() }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.fieldBg, RoundedCornerShape(Radii.md))
            .border(1.dp, colors.borderSoft, RoundedCornerShape(Radii.md))
            .padding(vertical = Spacing.s3)
            .semantics { contentDescription = description },
    ) {
        Canvas(Modifier.fillMaxWidth().height(canvasHeight)) {
            val row = CharArray(KIT_GROUP_WIDTH)
            for (index in 0 until KIT_GROUPS) {
                val start = index * KIT_GROUP_WIDTH
                val count = minOf(KIT_GROUP_WIDTH, kit.size - start)
                if (count <= 0) break
                for (offset in 0 until count) row[offset] = kit[start + offset].toInt().toChar()
                val x = (size.width - paint.measureText(row, 0, count)) / 2
                val y = lineHeight * index + (lineHeight - metrics.ascent - metrics.descent) / 2
                drawIntoCanvas { it.nativeCanvas.drawText(row, 0, count, x, y, paint) }
            }
            row.fill('\u0000')
        }
    }
}

private const val KIT_GROUP_WIDTH = 6

@Composable
fun CreateVaultScreen(
    name: TextFieldState,
    password: PasswordInput,
    confirmation: PasswordInput,
    problem: SetupProblem?,
    busy: Boolean,
    onCreate: () -> Unit,
    onCancel: () -> Unit,
    forSync: Boolean = false,
) {
    PageScreen(
        header = {
            PageHeader(
                if (forSync) Copy.CREATE_SYNC_TITLE else Copy.CREATE_TITLE,
                onBack = if (busy) null else onCancel,
            )
        },
        bottom = { PrimaryButton(Copy.CREATE_ACTION, onCreate, enabled = !busy) },
    ) {
        StepProgress(1)
        Spacer(Modifier.height(Spacing.s4))
        BodyText(if (forSync) Copy.CREATE_SYNC_BODY else Copy.CREATE_BODY)
        Spacer(Modifier.height(Spacing.s5))
        if (!forSync) {
            FilterField(name, Copy.VAULT_NAME, imeAction = ImeAction.Next)
            Spacer(Modifier.height(Spacing.s4))
        }
        PasswordField(
            input = password,
            label = Copy.MASTER_PASSWORD,
            enabled = !busy,
            autoFocus = false,
            imeAction = EditorInfo.IME_ACTION_NEXT,
        )
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = confirmation,
            label = Copy.CONFIRM_MASTER_PASSWORD,
            enabled = !busy,
            autoFocus = false,
            onSubmit = { if (!busy) onCreate() },
        )
        Spacer(Modifier.height(Spacing.s2))
        MetaText(Copy.CREATE_HINT)
        ErrorText(problem?.let(Copy::setupProblem), Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
fun KitScreen(
    kit: ByteArray?,
    readable: Boolean,
    saved: Boolean,
    problem: SetupProblem?,
    onToggleReadable: () -> Unit,
    onSave: () -> Unit,
    onContinue: () -> Unit,
) {
    KitPage(
        title = Copy.KIT_TITLE,
        body = Copy.KIT_BODY,
        step = 2,
        kit = kit,
        readable = readable,
        saved = saved,
        error = problem?.let(Copy::setupProblem),
        onToggleReadable = onToggleReadable,
        onSave = onSave,
        onContinue = onContinue,
    )
}

@Composable
internal fun KitPage(
    title: String,
    body: String,
    kit: ByteArray?,
    readable: Boolean,
    saved: Boolean,
    error: String?,
    onToggleReadable: () -> Unit,
    onSave: () -> Unit,
    onContinue: () -> Unit,
    step: Int? = null,
) {
    PageScreen(
        header = { PageHeader(title) },
        bottom = { PrimaryButton(Copy.KIT_CONTINUE, onContinue, enabled = kit != null) },
    ) {
        if (step != null) {
            StepProgress(step)
            Spacer(Modifier.height(Spacing.s4))
        }
        BodyText(body)
        Spacer(Modifier.height(Spacing.s5))
        if (kit != null) KitDisplay(kit, readable)
        Spacer(Modifier.height(Spacing.s2))
        TextAction(
            text = if (readable) Copy.KIT_READABLE_OFF else Copy.KIT_READABLE,
            onClick = onToggleReadable,
            modifier = Modifier.offset(x = -Spacing.s3),
            enabled = kit != null,
        )
        MetaText(Copy.KIT_READABLE_NOTE)
        Spacer(Modifier.height(Spacing.s4))
        SecondaryButton(Copy.KIT_SAVE, onSave, enabled = kit != null)
        if (saved) MetaText(Copy.KIT_SAVED, Modifier.padding(top = Spacing.s2))
        ErrorText(error, Modifier.padding(top = Spacing.s2))
        MetaText(Copy.KIT_NOT_IN_VAULT, Modifier.padding(top = Spacing.s4))
    }
}

@Composable
fun ConfirmKitScreen(
    groups: List<Int>,
    first: PasswordInput,
    second: PasswordInput,
    problem: SetupProblem?,
    busy: Boolean,
    onVerify: () -> Unit,
    onShowKit: () -> Unit,
) {
    ConfirmKitPage(
        groups = groups,
        first = first,
        second = second,
        step = 3,
        error = problem?.let(Copy::setupProblem),
        busy = busy,
        onVerify = onVerify,
        onShowKit = onShowKit,
    )
}

@Composable
internal fun ConfirmKitPage(
    groups: List<Int>,
    first: PasswordInput,
    second: PasswordInput,
    error: String?,
    busy: Boolean,
    onVerify: () -> Unit,
    onShowKit: () -> Unit,
    step: Int? = null,
) {
    PageScreen(
        header = { PageHeader(Copy.VERIFY_TITLE) },
        bottom = {
            ButtonStack {
                PrimaryButton(Copy.VERIFY_ACTION, onVerify, enabled = !busy)
                TextAction(Copy.VERIFY_SHOW_KIT, onShowKit, Modifier.fillMaxWidth(), enabled = !busy)
            }
        },
    ) {
        if (step != null) {
            StepProgress(step)
            Spacer(Modifier.height(Spacing.s4))
        }
        BodyText(Copy.VERIFY_BODY)
        Spacer(Modifier.height(Spacing.s5))
        PasswordField(
            input = first,
            label = Copy.kitGroup(groups.getOrElse(0) { 0 } + 1),
            enabled = !busy,
            imeAction = EditorInfo.IME_ACTION_NEXT,
        )
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = second,
            label = Copy.kitGroup(groups.getOrElse(1) { 1 } + 1),
            enabled = !busy,
            autoFocus = false,
            onSubmit = { if (!busy) onVerify() },
        )
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
        Spacer(Modifier.height(Spacing.s4))
    }
}

enum class SetupDoneAction {
    Import,
    Autofill,
    Backups,
    Sync,
}

@Composable
fun SetupDoneScreen(
    autofillSelected: Boolean,
    onOpen: () -> Unit,
    onAction: (SetupDoneAction) -> Unit,
) {
    PageScreen(
        header = {},
        bottom = { PrimaryButton(Copy.DONE_ACTION, onOpen) },
    ) {
        Spacer(Modifier.height(Spacing.s6))
        ReadyCheck()
        Spacer(Modifier.height(Spacing.s5))
        PageHeader(Copy.DONE_TITLE, display = true)
        Spacer(Modifier.height(Spacing.s1))
        BodyText(Copy.DONE_BODY)
        Spacer(Modifier.height(Spacing.s5))
        SectionLabel(Copy.DONE_NEXT_LABEL)
        val steps = listOf<@Composable () -> Unit>(
            {
                NextStepRow(
                    icon = R.drawable.ic_onboard_import,
                    title = Copy.DONE_IMPORT_TITLE,
                    detail = Copy.DONE_IMPORT_DETAIL,
                    onClick = { onAction(SetupDoneAction.Import) },
                    order = 1,
                )
            },
            {
                NextStepRow(
                    icon = if (autofillSelected) R.drawable.ic_onboard_check else R.drawable.ic_onboard_autofill,
                    title = if (autofillSelected) Copy.DONE_AUTOFILL_ON else Copy.DONE_AUTOFILL_TITLE,
                    detail = if (autofillSelected) null else Copy.DONE_AUTOFILL_DETAIL,
                    onClick = if (autofillSelected) null else ({ onAction(SetupDoneAction.Autofill) }),
                    order = 2,
                )
            },
            {
                NextStepRow(
                    icon = R.drawable.ic_backups,
                    title = Copy.DONE_BACKUP_TITLE,
                    detail = Copy.DONE_BACKUP_DETAIL,
                    onClick = { onAction(SetupDoneAction.Backups) },
                    order = 3,
                )
            },
            {
                NextStepRow(
                    icon = R.drawable.ic_onboard_sync,
                    title = Copy.DONE_SYNC_TITLE,
                    detail = Copy.DONE_SYNC_DETAIL,
                    onClick = { onAction(SetupDoneAction.Sync) },
                    order = 4,
                )
            },
        )
        CardList(steps, Modifier.padding(top = Spacing.s3)) { step -> step() }
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
fun SetupStuckScreen(
    problem: SetupProblem?,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onLock: () -> Unit,
) {
    PageScreen(
        header = { PageHeader(Copy.STUCK_TITLE) },
        bottom = {
            ButtonStack {
                PrimaryButton(Copy.LOCK, onLock)
                if (canRetry) SecondaryButton(Copy.RETRY, onRetry)
            }
        },
    ) {
        BodyText(Copy.STUCK_BODY)
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(problem?.let(Copy::setupProblem))
    }
}

@Composable
fun SetupCheckingScreen() {
    PageScreen(header = { PageHeader(Copy.SETUP_CHECKING) }) {}
}

@Composable
fun SetupRoute(
    model: SetupViewModel,
    autofillSelected: Boolean,
    onSaveKit: () -> Unit,
    onDoneAction: (SetupDoneAction) -> Unit,
) {
    when (model.step) {
        SetupStep.Create -> {
            val password = rememberPasswordInput()
            val confirmation = rememberPasswordInput()
            CreateVaultScreen(
                name = model.name,
                password = password,
                confirmation = confirmation,
                problem = model.problem,
                busy = model.busy,
                onCreate = { model.create(password.copyBytes(), confirmation.copyBytes()) },
                onCancel = { model.back() },
                forSync = model.forSync,
            )
        }
        SetupStep.Kit -> KitScreen(
            kit = model.kit,
            readable = model.kitReadable,
            saved = model.kitSaved,
            problem = model.problem,
            onToggleReadable = { if (model.kitReadable) model.stopReadingKit() else model.readKitAloud() },
            onSave = onSaveKit,
            onContinue = model::continueFromKit,
        )
        SetupStep.Confirm -> {
            val first = rememberPasswordInput()
            val second = rememberPasswordInput()
            ConfirmKitScreen(
                groups = model.confirmGroups,
                first = first,
                second = second,
                problem = model.problem,
                busy = model.busy,
                onVerify = { model.verify(first.copyBytes(), second.copyBytes()) },
                onShowKit = { model.back() },
            )
        }
        SetupStep.Done -> SetupDoneScreen(
            autofillSelected = autofillSelected,
            onOpen = model::finish,
            onAction = { action ->
                model.finish()
                onDoneAction(action)
            },
        )
        SetupStep.Stuck -> SetupStuckScreen(
            problem = model.problem,
            canRetry = (model.problem as? SetupProblem.Vault)?.kind != VaultErrorKind.SetupNotResumable,
            onRetry = model::retry,
            onLock = model::lock,
        )
        null -> Unit
    }
}
