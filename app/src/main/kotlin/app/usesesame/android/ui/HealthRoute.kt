package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.sesame
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

@Composable
fun HealthRoute(onBack: () -> Unit, onOpenItem: (ItemSummary) -> Unit) {
    val sessions = LocalContext.current.sesame.sessions
    val model: HealthViewModel = viewModel(
        factory = viewModelFactory {
            initializer { HealthViewModel(sessions, HandlerSearchScheduler()) }
        },
    )
    LifecycleStartEffect(model) {
        model.onShown()
        onStopOrDispose { model.onLeft() }
    }
    BackHandler(onBack = onBack)
    HealthScreen(
        content = model.content,
        onBack = onBack,
        onOpenItem = { onOpenItem(it.toSummary()) },
    )
}

private fun HealthItem.toSummary() = ItemSummary(id, ItemKind.Login, title, subtitle, false, null)
