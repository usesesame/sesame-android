package app.usesesame.android.vault

import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.generator.RustGeneratorEngine

fun createVaultEngine(syncService: () -> uniffi.sesame_mobile.SyncService? = { null }): VaultEngine =
    RustVaultEngine(syncService)

fun createGeneratorEngine(): GeneratorEngine = RustGeneratorEngine()
