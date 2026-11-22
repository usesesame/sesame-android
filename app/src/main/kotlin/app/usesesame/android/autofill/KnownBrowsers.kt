package app.usesesame.android.autofill

import app.usesesame.android.vault.FillTarget

enum class BrowserStanding {
    Recognised,
    ListedWithAnotherSigner,
    NotListed,
}

object KnownBrowsers {
    val SIGNERS: Map<String, Set<String>> = PrivilegedBrowsers.SIGNERS

    fun standing(target: FillTarget, signers: Map<String, Set<String>> = SIGNERS): BrowserStanding {
        val allowed = signers[target.packageName] ?: return BrowserStanding.NotListed
        val everySignerListed = target.signingCertSha256.isNotEmpty() &&
            target.signingCertSha256.all { it in allowed }
        return if (everySignerListed) BrowserStanding.Recognised else BrowserStanding.ListedWithAnotherSigner
    }

    fun isBrowser(target: FillTarget, signers: Map<String, Set<String>> = SIGNERS): Boolean =
        standing(target, signers) == BrowserStanding.Recognised
}
