package app.usesesame.android.ui

import android.app.Activity
import android.os.Build
import android.view.WindowManager

fun Activity.applySecureWindow(hideOverlays: Boolean) {
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        setRecentsScreenshotEnabled(false)
    }
    if (hideOverlays && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        window.setHideOverlayWindows(true)
    }
}
