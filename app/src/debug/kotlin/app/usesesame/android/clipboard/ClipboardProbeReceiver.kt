package app.usesesame.android.clipboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

const val CLIPBOARD_PROBE_VALUE = "fictional-process-death-secret"
const val CLIPBOARD_PROBE_CLEAR_MS = 6_000L
const val CLIPBOARD_PROBE_PROCESS = ":clipprobe"

class ClipboardProbeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        createSensitiveClipboard(context, clearAfterMs = CLIPBOARD_PROBE_CLEAR_MS).copy(CLIPBOARD_PROBE_VALUE)
    }
}
