package app.usesesame.android.session

class ManualScheduler : SearchScheduler {
    private class Delayed(val dueAt: Long, val action: () -> Unit) {
        var cancelled = false
    }

    var now = 0L
        private set
    var deferMain = false
    var shutdowns = 0
        private set
    private val delayed = mutableListOf<Delayed>()
    private val background = mutableListOf<() -> Unit>()
    private val main = mutableListOf<() -> Unit>()

    override fun postDelayed(delayMs: Long, action: () -> Unit): () -> Unit {
        val entry = Delayed(now + delayMs, action)
        delayed.add(entry)
        return { entry.cancelled = true }
    }

    override fun runInBackground(work: () -> Unit) {
        background.add(work)
    }

    override fun runOnMain(action: () -> Unit) {
        if (deferMain) main.add(action) else action()
    }

    override fun shutdown() {
        shutdowns += 1
    }

    fun advance(ms: Long) {
        now += ms
        val due = delayed.filter { !it.cancelled && it.dueAt <= now }.sortedBy { it.dueAt }
        delayed.removeAll(due.toSet())
        due.forEach { it.action() }
    }

    fun pendingDelayed() = delayed.count { !it.cancelled }

    fun runBackground() {
        while (background.isNotEmpty()) background.removeAt(0)()
    }

    fun runMain() {
        while (main.isNotEmpty()) main.removeAt(0)()
    }

    fun settle() {
        do {
            runBackground()
            runMain()
        } while (background.isNotEmpty() || main.isNotEmpty())
    }
}

class NoIdleScheduler : IdleScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
    override fun cancel() = Unit
}
