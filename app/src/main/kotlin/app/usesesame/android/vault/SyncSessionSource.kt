package app.usesesame.android.vault

import uniffi.sesame_mobile.VaultSession

interface SyncSessionSource {
    fun syncSession(): VaultSession?
}
