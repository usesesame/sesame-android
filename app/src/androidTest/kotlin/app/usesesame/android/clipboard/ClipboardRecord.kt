package app.usesesame.android.clipboard

import java.io.File

fun File.isGoneOrMarkedAsBlindCleared(): Boolean = !exists() || readLines().getOrNull(3) == "1"
