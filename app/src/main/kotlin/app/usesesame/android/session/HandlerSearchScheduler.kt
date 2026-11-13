package app.usesesame.android.session

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

class HandlerSearchScheduler(threads: Int = 1) : SearchScheduler {
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(threads) { runnable ->
        Thread(runnable, "sesame-search").apply { isDaemon = true }
    }

    override fun postDelayed(delayMs: Long, action: () -> Unit): () -> Unit {
        val runnable = Runnable { action() }
        handler.postDelayed(runnable, delayMs)
        return { handler.removeCallbacks(runnable) }
    }

    override fun runInBackground(work: () -> Unit) {
        executor.execute(work)
    }

    override fun runOnMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else handler.post(action)
    }

    override fun shutdown() {
        executor.shutdownNow()
    }
}
