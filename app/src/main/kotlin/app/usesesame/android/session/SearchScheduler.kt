package app.usesesame.android.session

interface SearchScheduler {
    fun postDelayed(delayMs: Long, action: () -> Unit): () -> Unit
    fun runInBackground(work: () -> Unit)
    fun runOnMain(action: () -> Unit)
    fun shutdown()
}
