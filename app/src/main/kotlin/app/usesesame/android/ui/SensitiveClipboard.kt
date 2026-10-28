package app.usesesame.android.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import java.util.UUID

const val CLIPBOARD_CLEAR_MS: Long = 45_000

private const val CLIP_LABEL = "Sesame"
private const val OWNER_KEY = "app.usesesame.android.clip_owner"

interface SecretClipboard {
    fun copy(bytes: ByteArray)
}

class SensitiveClipboard(
    context: Context,
    private val clearAfterMs: Long = CLIPBOARD_CLEAR_MS,
) : SecretClipboard {
    private val manager = context.getSystemService(ClipboardManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var pendingClear: Runnable? = null

    override fun copy(bytes: ByteArray) {
        val owner = UUID.randomUUID().toString()
        val clip = ClipData.newPlainText(CLIP_LABEL, String(bytes, Charsets.UTF_8))
        clip.description.extras = PersistableBundle().apply {
            putString(OWNER_KEY, owner)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(clip)
        pendingClear?.let(handler::removeCallbacks)
        val clear = Runnable { clearIfStillOurs(owner) }
        pendingClear = clear
        handler.postDelayed(clear, clearAfterMs)
    }

    private fun clearIfStillOurs(owner: String) {
        pendingClear = null
        val current = manager.primaryClipDescription?.extras?.getString(OWNER_KEY)
        if (current == owner) manager.clearPrimaryClip()
    }
}
