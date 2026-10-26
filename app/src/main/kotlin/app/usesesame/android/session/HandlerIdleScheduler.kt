package app.usesesame.android.session

import android.os.Handler
import android.os.Looper

class HandlerIdleScheduler : IdleScheduler {
    private val handler = Handler(Looper.getMainLooper())
    private val token = Any()

    override fun postDelayed(delayMs: Long, action: () -> Unit) {
        handler.postDelayed(action, token, delayMs)
    }

    override fun cancel() {
        handler.removeCallbacksAndMessages(token)
    }
}
