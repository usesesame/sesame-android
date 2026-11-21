package app.usesesame.android.autofill

import app.usesesame.android.vault.FillTarget

object KnownBrowsers {
    val SIGNERS: Map<String, Set<String>> = mapOf(
        "com.android.chrome" to setOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),
    )

    fun isBrowser(target: FillTarget, signers: Map<String, Set<String>> = SIGNERS): Boolean {
        val allowed = signers[target.packageName] ?: return false
        return target.signingCertSha256.isNotEmpty() && target.signingCertSha256.all { it in allowed }
    }
}
