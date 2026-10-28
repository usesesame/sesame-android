package app.usesesame.android.clipboard

import app.usesesame.android.session.IdleScheduler

const val CLIPBOARD_CLEAR_MS: Long = 30_000

interface ClipboardPort {
    fun put(text: String, token: String)
    fun holds(token: String): Boolean
    fun clear()
}

class SensitiveClipboard(
    private val port: ClipboardPort,
    private val scheduler: IdleScheduler,
    private val newToken: () -> String,
    private val clearAfterMs: Long = CLIPBOARD_CLEAR_MS,
) {
    fun copy(text: String) {
        scheduler.cancel()
        val token = newToken()
        port.put(text, token)
        scheduler.postDelayed(clearAfterMs) { clearIfStillOurs(token) }
    }

    private fun clearIfStillOurs(token: String) {
        if (port.holds(token)) port.clear()
    }
}
