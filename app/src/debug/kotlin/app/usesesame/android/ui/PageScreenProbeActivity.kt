package app.usesesame.android.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing

private const val PROBE_FONT_SCALE = 2f
private val ROOMY_HEIGHT = 420.dp
private val COMPACT_HEIGHT = 220.dp

class PageScreenProbeActivity : ComponentActivity() {
    private var compact by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ProbePage(compact)
        }
    }

    fun constrain() {
        compact = true
    }
}

@Composable
private fun ProbePage(compact: Boolean) {
    val density = LocalDensity.current
    val name = remember { TextFieldState() }
    val note = remember { TextFieldState() }
    val secret = rememberPasswordInput()
    var secretPending by remember { mutableStateOf(false) }
    CompositionLocalProvider(LocalDensity provides Density(density.density, PROBE_FONT_SCALE)) {
        SesameTheme {
            Box(Modifier.fillMaxSize().background(SesameTheme.colors.sheet)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(if (compact) COMPACT_HEIGHT else ROOMY_HEIGHT)
                        .align(Alignment.TopCenter),
                ) {
                    PageScreen(
                        header = {
                            PageHeader(
                                title = "New login",
                                actions = { TextAction(Copy.CANCEL, {}) },
                            )
                        },
                        bottom = { PrimaryButton(Copy.SAVE, {}) },
                    ) {
                        TextInputField(name, "Login name")
                        Spacer(Modifier.height(Spacing.s4))
                        PasswordField(
                            input = secret,
                            label = Copy.FIELD_PASSWORD,
                            autoFocus = false,
                            onChanged = { secretPending = !secret.isEmpty },
                        )
                        Text(if (secretPending) "Secret pending" else "Secret empty")
                        Spacer(Modifier.height(Spacing.s4))
                        TextInputField(note, "Note")
                        Spacer(Modifier.height(320.dp))
                    }
                }
            }
        }
    }
}
