package app.usesesame.android

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.usesesame.android.biometric.AndroidBiometricKeys
import app.usesesame.android.biometric.BiometricUnlock
import app.usesesame.android.biometric.OldQuickUnlock
import app.usesesame.android.clipboard.SensitiveClipboard
import app.usesesame.android.clipboard.createSensitiveClipboard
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
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.settings.AppSettings
import app.usesesame.android.settings.ThemeSettings
import app.usesesame.android.sync.KeystoreDeviceProtector
import app.usesesame.android.sync.RustSyncGateway
import app.usesesame.android.sync.SyncAuthority
import app.usesesame.android.sync.SyncController
import app.usesesame.android.sync.SyncHttpTransport
import app.usesesame.android.sync.UniFfiSyncDeviceProtector
import app.usesesame.android.sync.UniFfiSyncTransport
import app.usesesame.android.vault.VaultRepository
import app.usesesame.android.vault.createGeneratorEngine
import app.usesesame.android.vault.createVaultEngine
import java.io.File

class SesameApp : Application() {
    lateinit var sessions: SessionHolder
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var theme: ThemeSettings
        private set
    lateinit var repository: VaultRepository
        private set
    lateinit var biometric: BiometricUnlock
        private set
    lateinit var oldQuickUnlock: OldQuickUnlock
        private set
    lateinit var generator: GeneratorEngine
        private set
    lateinit var clipboard: SensitiveClipboard
        private set
    lateinit var pcLink: PcLinkController
        private set
    lateinit var pcLinkAuthority: PcLinkAuthority
        private set
    lateinit var sync: SyncController
        private set
    lateinit var syncAuthority: SyncAuthority
        private set

    override fun onCreate() {
        super.onCreate()
        val syncService = lazy {
            uniffi.sesame_mobile.SyncService(
                syncDir = File(noBackupFilesDir, "sync").absolutePath,
                appVersion = BuildConfig.VERSION_NAME,
                officialServerUrl = BuildConfig.sesameApiBaseUrl,
                officialCapabilityKey = BuildConfig.sesameCapabilityPublicKey,
                transport = UniFfiSyncTransport(
                    SyncHttpTransport(allowLoopback = BuildConfig.DEBUG),
                ),
                protector = UniFfiSyncDeviceProtector(KeystoreDeviceProtector()),
            )
        }
        val engine = createVaultEngine { runCatching { syncService.value }.getOrNull() }
        val preferences = getSharedPreferences("app-settings", MODE_PRIVATE)
        settings = AppSettings(
            { if (preferences.contains("auto-lock-ms")) preferences.getLong("auto-lock-ms", 300_000) else null },
            { preferences.edit().putLong("auto-lock-ms", it).commit() },
        )
        theme = ThemeSettings(
            { preferences.getString("theme", null) },
            { preferences.edit().putString("theme", it).commit() },
        )
        sessions = SessionHolder(
            engine,
            SystemClock::elapsedRealtime,
            HandlerIdleScheduler(),
            settings.choice.milliseconds,
            onVaultWrite = { sync.onVaultSaved() },
            onUnlockRetired = { biometric.turnOff() },
        )
        repository = VaultRepository(File(filesDir, "vault"), engine)
        oldQuickUnlock = OldQuickUnlock(File(noBackupFilesDir, "device-unlock.v1"))
        sessions.addUnlockListener { oldQuickUnlock.remove() }
        biometric = BiometricUnlock(
            File(noBackupFilesDir, "biometric-unlock.bin"),
            AndroidBiometricKeys(),
            sessions,
        ) { repository.vaultPath }
        generator = createGeneratorEngine()
        clipboard = createSensitiveClipboard(this)
        clipboard.settle()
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
        val syncScheduler = HandlerSearchScheduler(threads = 2)
        syncAuthority = SyncAuthority { sessions.currentEpoch() }
        sync = SyncController(
            gateway = RustSyncGateway { syncService.value },
            sessions = sessions,
            scheduler = syncScheduler,
            authority = syncAuthority,
        )
        sessions.addLockListener { syncAuthority.invalidate() }
        sessions.addUnlockListener { sync.onUnlocked() }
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
