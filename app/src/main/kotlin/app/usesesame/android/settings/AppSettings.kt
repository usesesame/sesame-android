package app.usesesame.android.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class AutoLockChoice(val milliseconds: Long, val label: String) {
    OneMinute(60_000, "After 1 minute"),
    FiveMinutes(300_000, "After 5 minutes"),
    FifteenMinutes(900_000, "After 15 minutes"),
}

class AppSettings(read: () -> Long?, private val write: (Long) -> Boolean) {
    var choice by mutableStateOf(readChoice(read))
        private set

    fun select(choice: AutoLockChoice): Boolean {
        if (!runCatching { write(choice.milliseconds) }.getOrDefault(false)) return false
        this.choice = choice
        return true
    }
}

private fun readChoice(read: () -> Long?): AutoLockChoice {
    val stored = runCatching(read).getOrNull()
    return AutoLockChoice.entries.firstOrNull { it.milliseconds == stored } ?: AutoLockChoice.FiveMinutes
}
