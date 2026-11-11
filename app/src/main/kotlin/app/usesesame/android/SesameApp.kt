package app.usesesame.android

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.usesesame.android.clipboard.AndroidClipboardPort
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.pclink.AndroidPcDiscovery
import app.usesesame.android.pclink.AndroidPcLinkCipher
import app.usesesame.android.pclink.AndroidPcLinkKeys
import app.usesesame.android.pclink.PcCandidateStore
import app.usesesame.android.pclink.PcHttpTransport
import app.usesesame.android.pclink.PcLinkAuthority
import app.usesesame.android.pclink.PcLinkController
import app.usesesame.android.pclink.PcLinkFileStore
import app.usesesame.android.session.HandlerIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.settings.AppSettings
import app.usesesame.android.vault.VaultRepository
import app.usesesame.android.vault.createGeneratorEngine
import app.usesesame.android.vault.createVaultEngine
import java.io.File
import java.util.UUID

class SesameApp : Application() {
    lateinit var sessions: SessionHolder
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var repository: VaultRepository
        private set
    lateinit var generator: GeneratorEngine
        private set
    lateinit var clipboard: SensitiveClipboard
        private set
    lateinit var pcLink: PcLinkController
        private set
    lateinit var pcLinkAuthority: PcLinkAuthority
        private set

    override fun onCreate() {
        super.onCreate()
        val engine = createVaultEngine()
        val preferences = getSharedPreferences("app-settings", MODE_PRIVATE)
        settings = AppSettings(
            { if (preferences.contains("auto-lock-ms")) preferences.getLong("auto-lock-ms", 300_000) else null },
            { preferences.edit().putLong("auto-lock-ms", it).commit() },
        )
        sessions = SessionHolder(engine, SystemClock::elapsedRealtime, HandlerIdleScheduler(), settings.choice.milliseconds)
        repository = VaultRepository(File(filesDir, "vault"), engine)
        generator = createGeneratorEngine()
        clipboard = SensitiveClipboard(
            AndroidClipboardPort(this),
            HandlerIdleScheduler(),
            { UUID.randomUUID().toString() },
        )
        val pcLinkDirectory = File(noBackupFilesDir, "pc-link")
        val pcLinkCipher = AndroidPcLinkCipher()
        val pcLinkKeys = AndroidPcLinkKeys(pcLinkCipher)
        val pcLinkCandidates = PcCandidateStore(File(pcLinkDirectory, "candidates"))
        pcLinkCandidates.deleteAll()
        pcLinkAuthority = PcLinkAuthority { sessions.currentEpoch() }
        sessions.addLockListener { pcLinkAuthority.invalidate() }
        pcLink = PcLinkController(
            store = PcLinkFileStore(File(pcLinkDirectory, "link.bin"), pcLinkCipher),
            keys = pcLinkKeys,
            transport = PcHttpTransport(pcLinkKeys),
            discovery = AndroidPcDiscovery(this),
            candidates = pcLinkCandidates,
            sessions = sessions,
            repository = repository,
            authority = pcLinkAuthority,
            elapsed = SystemClock::elapsedRealtime,
            wallClock = System::currentTimeMillis,
        )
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
