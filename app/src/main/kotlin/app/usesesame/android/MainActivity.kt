package app.usesesame.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import uniffi.sesame_mobile.coreApiVersion

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SesameTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    CoreVersionScreen()
                }
            }
        }
    }
}

@Composable
private fun CoreVersionScreen() {
    val version = remember { coreApiVersion() }
    Column(modifier = Modifier.safeDrawingPadding().padding(24.dp)) {
        Text(text = "Sesame", style = MaterialTheme.typography.headlineMedium)
        Text(text = coreApiVersionLabel(version), style = MaterialTheme.typography.bodyLarge)
    }
}
