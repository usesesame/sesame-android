package app.usesesame.android.ui

import app.usesesame.android.vault.VaultErrorKind

object PasswordChangeCopy {
    const val TITLE = "Change master password"
    const val STEP_CREDENTIALS = "Step 1 of 2"
    const val STEP_NEW_PASSWORD = "Step 2 of 2"
    const val EXPLANATION =
        "This makes a new encryption key and a new recovery kit for your vault. " +
            "Your old recovery kit stops working. " +
            "Sesame also removes the safety copies of your vault on this phone, " +
            "because they still open with your old master password."
    const val SYNC_PAUSE_BODY =
        "This phone is in Sync. Changing the master password gives the vault a new key, so Sync will pause on this phone and Sesame will send nothing until you join again. To join again, open Sync after the change, choose Remove Sync and start again, and link this phone again with a new website code. Then enter a new pairing code from another device."
    const val SYNC_PAUSE_CANCEL = "Cancel and keep Sync running"
    const val CURRENT_PASSWORD = "Current master password"
    const val CURRENT_PASSWORD_NOTE =
        "You can leave this empty. Sesame checks your recovery kit."
    const val RECOVERY_KIT = "Recovery kit"
    const val RECOVERY_KIT_NOTE = "Enter the recovery kit you saved when you set up this vault."
    const val CONTINUE = "Continue"
    const val NEW_PASSWORD = "New master password"
    const val CONFIRM_NEW_PASSWORD = "Confirm new master password"
    const val NEW_PASSWORD_HINT = "Use at least 12 characters. A memorable passphrase is usually best."
    const val ACTION = "Change master password"
    const val PASSWORDS_DIFFER = "Those new passwords do not match."
    const val NEW_PASSWORD_TOO_LONG = "That new password is too long, so choose a shorter one."
    const val KIT_TITLE = "Write down your new recovery kit"
    const val KIT_BODY =
        "This kit replaces your old one, and the old one no longer works. Sesame will not show this kit again."
    const val DONE_TITLE = "Master password changed"
    const val DONE_BODY =
        "Your master password is changed. Your new recovery kit is the only one that works now."
    const val DONE_ACTION = "Done"
    const val INPUT_UNREADABLE = "Sesame could not read what you entered. Check it and try again."
    const val PASSWORD_INCORRECT = "Your current master password is not correct."

    fun leftoverCopies(count: UInt?): String? = when {
        count == null ->
            "Sesame could not check whether it removed the safety copies on this phone. Any remaining copies may still open with your old master password."
        count == 0u -> null
        count == 1u ->
            "Sesame could not remove 1 safety copy on this phone. It still opens with your old master password."
        else ->
            "Sesame could not remove $count safety copies on this phone. They still open with your old master password."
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
