package app.usesesame.android.ui

import app.usesesame.android.vault.VaultErrorKind

object PasswordChangeCopy {
    const val TITLE = "Change master password"
    const val STEP_CREDENTIALS = "Step 1 of 2"
    const val STEP_NEW_PASSWORD = "Step 2 of 2"
    const val EXPLANATION =
        "You also get a new recovery kit, and the old one stops working. Safety copies on this phone are deleted."
    const val CURRENT_PASSWORD = "Current master password"
    const val CURRENT_PASSWORD_NOTE = "Leave this empty if you forgot it."
    const val RECOVERY_KIT = "Recovery kit"
    const val CONTINUE = "Continue"
    const val NEW_PASSWORD = "New master password"
    const val CONFIRM_NEW_PASSWORD = "Confirm new master password"
    const val NEW_PASSWORD_HINT = "At least 12 characters. A passphrase works well."
    const val ACTION = "Change master password"
    const val PASSWORDS_DIFFER = "The passwords don't match."
    const val NEW_PASSWORD_TOO_LONG = "That password is too long."
    const val KIT_TITLE = "Write this down"
    const val KIT_BODY = "Your old recovery kit no longer works. You see this one only once."
    const val DONE_TITLE = "Master password changed"
    const val DONE_BODY = "Only your new recovery kit works now."
    const val DONE_ACTION = "Done"
    const val INPUT_UNREADABLE = "Check what you entered and try again."
    const val PASSWORD_INCORRECT = "Wrong current password."

    fun leftoverCopies(count: UInt?): String? = when {
        count == null ->
            "Sesame couldn't check the old safety copies. They may still open with your old password."
        count == 0u -> null
        count == 1u ->
            "Sesame couldn't delete 1 safety copy. It still opens with your old password."
        else ->
            "Sesame couldn't delete $count safety copies. They still open with your old password."
    }

    fun problem(problem: PasswordChangeProblem): String = when (problem) {
        is PasswordChangeProblem.Vault -> errorMessage(problem.kind)
        is PasswordChangeProblem.Policy -> Copy.policyMessage(problem.rule)
        PasswordChangeProblem.PasswordsDiffer -> PASSWORDS_DIFFER
        PasswordChangeProblem.PasswordTooLong -> NEW_PASSWORD_TOO_LONG
        PasswordChangeProblem.GroupsDiffer -> Copy.SETUP_GROUPS_DIFFER
        PasswordChangeProblem.GroupsStillDiffer -> Copy.SETUP_GROUPS_STILL_DIFFER
        PasswordChangeProblem.SaveFailed -> Copy.SETUP_SAVE_FAILED
    }

    fun errorMessage(kind: VaultErrorKind): String = when (kind) {
        VaultErrorKind.PasswordIncorrect -> PASSWORD_INCORRECT
        VaultErrorKind.InvalidInput -> INPUT_UNREADABLE
        else -> Copy.errorMessage(kind)
    }
}
