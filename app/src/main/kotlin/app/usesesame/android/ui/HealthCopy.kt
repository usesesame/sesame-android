package app.usesesame.android.ui

import app.usesesame.android.vault.FindingKind

object HealthCopy {
    const val TITLE = "Security"
    const val START = "Start fixing"
    const val NO_ISSUES = "No issues"
    const val NO_LOGINS = "This vault has no logins."

    fun summary(clean: Int, total: Int): String =
        if (total == 0) NO_LOGINS else "$clean of $total ${if (total == 1) "login" else "logins"} in good shape"

    fun verdict(clean: Int, total: Int): String {
        val affected = total - clean
        return when {
            total == 0 -> NO_LOGINS
            affected == 0 -> "All logins look good"
            affected == 1 -> "1 login needs a look"
            else -> "$affected logins need a look"
        }
    }

    fun clearCount(count: Int) = "$count ${if (count == 1) "category" else "categories"} clear"

    fun sameOn(count: Int) = "Same password on $count logins"

    fun categoryTitle(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "Reused passwords"
        FindingKind.CompromisedPattern -> "Unsafe password patterns"
        FindingKind.Weak -> "Weak passwords"
        FindingKind.Common -> "Common passwords"
        FindingKind.Old -> "Old passwords"
        FindingKind.Duplicate -> "Duplicate logins"
        FindingKind.MissingWebsite -> "Missing website"
        FindingKind.MissingTwoFactor -> "Missing two-factor code"
        FindingKind.MissingRecovery -> "Missing recovery details"
        FindingKind.ExpiredCard -> "Expired cards"
        FindingKind.ExpiringCard -> "Cards expiring soon"
        FindingKind.TwoFactorSite -> "Sites that offer two-factor"
    }

    fun activeText(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "One leaked account could expose another"
        FindingKind.CompromisedPattern -> "Predictable sequences, repeated characters or account details"
        FindingKind.Weak -> "Short or low-variety passwords to replace"
        FindingKind.Common -> "Passwords attackers are likely to try first"
        FindingKind.Old -> "Not changed in over a year"
        FindingKind.Duplicate -> "Logins with the same website and username"
        FindingKind.MissingWebsite -> "Add a website to make this login easier to find"
        FindingKind.MissingTwoFactor -> "Add a two-factor code if you use one"
        FindingKind.MissingRecovery -> "Add recovery details or mark them not applicable"
        FindingKind.ExpiredCard -> "These cards have passed their expiry date"
        FindingKind.ExpiringCard -> "These cards expire within 30 days"
        FindingKind.TwoFactorSite -> "The offline directory lists two-factor or passkey support for these sites"
    }

    fun clearText(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "No reused passwords found"
        FindingKind.CompromisedPattern -> "No unsafe password patterns found"
        FindingKind.Weak -> "No weak passwords found"
        FindingKind.Common -> "No common passwords found"
        FindingKind.Old -> "Every password was changed in the last year"
        FindingKind.Duplicate -> "No duplicate logins found"
        FindingKind.MissingWebsite -> "Every login has a website"
        FindingKind.MissingTwoFactor -> "Every login has a two-factor code"
        FindingKind.MissingRecovery -> "No missing recovery details found"
        FindingKind.ExpiredCard -> "No expired cards found"
        FindingKind.ExpiringCard -> "No cards expire within 30 days"
        FindingKind.TwoFactorSite -> "No listed sites found"
    }

    fun sectionDescription(kind: FindingKind, count: Int) = "${categoryTitle(kind)}, $count"
}
