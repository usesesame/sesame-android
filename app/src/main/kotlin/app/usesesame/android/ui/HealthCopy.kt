package app.usesesame.android.ui

import app.usesesame.android.vault.FindingKind

object HealthCopy {
    const val TITLE = "Security"
    const val START = "Start fixing"
    const val EVERYTHING = "Everything"
    const val FIRST = "Fix these first"
    const val LATER = "When you have time"
    const val KINDS = "Kinds of problem"
    const val NO_LOGINS = "No saved logins"
    const val NOTHING_FOUND = "No issues found"
    const val OTHER_CHECKS = "A few things to check"

    fun verdict(affected: Int, total: Int, anyFound: Boolean): String = when {
        affected == 1 -> "1 login needs a look"
        affected > 1 -> "$affected logins need a look"
        anyFound -> OTHER_CHECKS
        total == 0 -> NO_LOGINS
        else -> NOTHING_FOUND
    }

    fun checked(total: Int) = "$total ${if (total == 1) "login" else "logins"} checked"

    fun passed(count: Int) = "$count ${if (count == 1) "check" else "checks"} passed"

    fun sameOn(count: Int) = "Same password on $count logins"

    fun reasons(kinds: List<FindingKind>, chosen: FindingKind?): String? {
        val words = kinds.filter { it != chosen }.map(::short)
        if (words.isEmpty()) return null
        val first = if (chosen == null) words.first() else "Also ${words.first().lowercase()}"
        val second = words.getOrNull(1)?.lowercase() ?: return first
        return if (words.size == 2) "$first, $second" else "$first, $second and ${words.size - 2} more"
    }

    fun short(kind: FindingKind): String = when (kind) {
        FindingKind.Weak -> "Weak"
        FindingKind.Common -> "Common"
        FindingKind.Reused -> "Reused"
        FindingKind.CompromisedPattern -> "Predictable"
        FindingKind.ExpiredCard -> "Expired card"
        FindingKind.ExpiringCard -> "Card ends soon"
        FindingKind.Old -> "Over a year old"
        FindingKind.Duplicate -> "Duplicate"
        FindingKind.MissingWebsite -> "No website"
        FindingKind.MissingTwoFactor -> "No two-step code"
        FindingKind.MissingRecovery -> "Recovery not checked"
        FindingKind.TwoFactorSite -> "Can use two-step"
    }

    fun title(kind: FindingKind): String = when (kind) {
        FindingKind.Weak -> "Weak passwords"
        FindingKind.Common -> "Common passwords"
        FindingKind.Reused -> "Reused passwords"
        FindingKind.CompromisedPattern -> "Predictable patterns"
        FindingKind.ExpiredCard -> "Expired cards"
        FindingKind.ExpiringCard -> "Cards expiring soon"
        FindingKind.Old -> "Old passwords"
        FindingKind.Duplicate -> "Duplicates"
        FindingKind.MissingWebsite -> "Website address missing"
        FindingKind.MissingTwoFactor -> "No two-step code saved"
        FindingKind.MissingRecovery -> "Recovery details to review"
        FindingKind.TwoFactorSite -> "Sites that offer two-step sign-in"
    }

    fun hint(kind: FindingKind): String? = when (kind) {
        FindingKind.Weak, FindingKind.Common, FindingKind.Reused, FindingKind.CompromisedPattern -> null
        FindingKind.ExpiredCard -> "Replace these cards before a payment fails."
        FindingKind.ExpiringCard -> "These cards stop working within 30 days."
        FindingKind.Old -> "These passwords have stayed the same for over a year."
        FindingKind.Duplicate -> "Check whether you still need each login."
        FindingKind.MissingWebsite -> "Add one so Sesame can fill it."
        FindingKind.MissingTwoFactor -> "Add one if the site supports it."
        FindingKind.MissingRecovery -> "Check how you can recover access to these accounts."
        FindingKind.TwoFactorSite ->
            "Sesame can't tell if you turned it on there. If you did, add the code here."
    }

    fun passedText(kind: FindingKind): String = when (kind) {
        FindingKind.Weak -> "No weak passwords"
        FindingKind.Common -> "No common passwords"
        FindingKind.Reused -> "No reused passwords"
        FindingKind.CompromisedPattern -> "No predictable patterns"
        FindingKind.ExpiredCard -> "No expired cards"
        FindingKind.ExpiringCard -> "No cards expiring soon"
        FindingKind.Old -> "No old passwords"
        FindingKind.Duplicate -> "No duplicates"
        FindingKind.MissingWebsite -> "Every login has a website"
        FindingKind.MissingTwoFactor -> "Every login has a two-step code"
        FindingKind.MissingRecovery -> "Recovery details reviewed"
        FindingKind.TwoFactorSite -> "No known sites waiting for a code"
    }
}
