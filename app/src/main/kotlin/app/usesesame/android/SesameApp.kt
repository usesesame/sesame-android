package app.usesesame.android

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.usesesame.android.session.HandlerIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.ui.SensitiveClipboard
import app.usesesame.android.vault.VaultRepository
import app.usesesame.android.vault.createVaultEngine
import java.io.File

class SesameApp : Application() {
    lateinit var sessions: SessionHolder
        private set
    lateinit var repository: VaultRepository
        private set
    lateinit var clipboard: SensitiveClipboard
        private set

    override fun onCreate() {
        super.onCreate()
        val engine = createVaultEngine()
        sessions = SessionHolder(engine, SystemClock::elapsedRealtime, HandlerIdleScheduler())
        repository = VaultRepository(File(filesDir, "vault"), engine)
        clipboard = SensitiveClipboard(this)
        val screenOff = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                sessions.lock()
            }
        }
        ContextCompat.registerReceiver(
            this,
            screenOff,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}

val Context.sesame: SesameApp
    get() = applicationContext as SesameApp
