package app.usesesame.android.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.usesesame.android.sesame
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.theme.SesameTheme

class ImportProbeActivity : ComponentActivity() {
    val model: ImportViewModel by viewModels {
        viewModelFactory { initializer { ImportViewModel(sesame.sessions, HandlerSearchScheduler()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SesameTheme { ImportRoute(model, onClose = {}) }
        }
    }
}
