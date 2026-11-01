package app.usesesame.android.ui

import app.usesesame.android.vault.FindingKind

object HealthCopy {
    const val TITLE = "Password health"
    const val NO_ISSUES = "No issues"
    const val NO_LOGINS = "This vault has no logins."

    fun summary(clean: Int, total: Int): String =
        if (total == 0) NO_LOGINS else "$clean of $total ${if (total == 1) "login" else "logins"} in good shape"

    fun clearCount(count: Int) = "$count ${if (count == 1) "category" else "categories"} clear"

    fun sameOn(count: Int) = "Same password on $count logins"

    fun categoryTitle(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "Reused passwords"
        FindingKind.CompromisedPattern -> "Unsafe password patterns"
        FindingKind.Weak -> "Weak passwords"
        FindingKind.Common -> "Common passwords"
        FindingKind.Old -> "Old passwords"
    }

    fun activeText(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "One leaked account could expose another"
        FindingKind.CompromisedPattern -> "Predictable sequences, repeated characters or account details"
        FindingKind.Weak -> "Short or low-variety passwords to replace"
        FindingKind.Common -> "Passwords attackers are likely to try first"
        FindingKind.Old -> "Not changed in over a year"
    }

    fun clearText(kind: FindingKind): String = when (kind) {
        FindingKind.Reused -> "No reused passwords found"
        FindingKind.CompromisedPattern -> "No unsafe password patterns found"
        FindingKind.Weak -> "No weak passwords found"
        FindingKind.Common -> "No common passwords found"
        FindingKind.Old -> "Every password was changed in the last year"
    }

    fun sectionDescription(kind: FindingKind, count: Int) = "${categoryTitle(kind)}, $count"
}
