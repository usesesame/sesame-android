package app.usesesame.android.autofill

import app.usesesame.android.vault.FillTarget

object KnownBrowsers {
    val SIGNERS: Map<String, Set<String>> = PrivilegedBrowsers.SIGNERS

    fun isBrowser(target: FillTarget, signers: Map<String, Set<String>> = SIGNERS): Boolean {
        val allowed = signers[target.packageName] ?: return false
        return target.signingCertSha256.isNotEmpty() && target.signingCertSha256.all { it in allowed }
    }
}
