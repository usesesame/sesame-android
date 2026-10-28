package app.usesesame.android.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

private const val CLIP_LABEL = "Sesame"
private const val TOKEN_KEY = "app.usesesame.android.clip_token"

class AndroidClipboardPort(context: Context) : ClipboardPort {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    override fun put(text: String, token: String) {
        val description = ClipDescription(CLIP_LABEL, arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN))
        description.extras = PersistableBundle().apply {
            putString(TOKEN_KEY, token)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager.setPrimaryClip(ClipData(description, ClipData.Item(text)))
    }

    override fun holds(token: String): Boolean =
        manager.primaryClipDescription?.extras?.getString(TOKEN_KEY) == token

    override fun clear() {
        manager.clearPrimaryClip()
    }
}
