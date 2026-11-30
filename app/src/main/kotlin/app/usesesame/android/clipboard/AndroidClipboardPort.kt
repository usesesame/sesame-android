package app.usesesame.android.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle

private const val CLIP_LABEL = "Sesame"
private const val TOKEN_KEY = "app.usesesame.android.clip_token"
const val SENSITIVE_EXTRA_KEY = "android.content.extra.IS_SENSITIVE"

class AndroidClipboardPort(context: Context) : ClipboardPort {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    override fun put(text: String, token: String) {
        val description = ClipDescription(CLIP_LABEL, arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN))
        description.extras = PersistableBundle().apply {
            putString(TOKEN_KEY, token)
            putBoolean(SENSITIVE_EXTRA_KEY, true)
        }
        manager.setPrimaryClip(ClipData(description, ClipData.Item(text)))
    }

    override fun read(): ClipReading {
        val description = manager.primaryClipDescription ?: return ClipReading.Unreadable
        return ClipReading.Readable(description.extras?.getString(TOKEN_KEY))
    }

    override fun clear() {
        manager.clearPrimaryClip()
    }

    override fun watch(onChange: () -> Unit) {
        manager.addPrimaryClipChangedListener { onChange() }
    }
}
