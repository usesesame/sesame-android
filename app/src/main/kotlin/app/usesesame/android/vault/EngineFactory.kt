package app.usesesame.android.vault

import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.generator.RustGeneratorEngine

fun createVaultEngine(): VaultEngine = RustVaultEngine()

fun createGeneratorEngine(): GeneratorEngine = RustGeneratorEngine()
