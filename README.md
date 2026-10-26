# Sesame Android

This is the Android app for Sesame. It is a Kotlin and Jetpack Compose shell around a Rust library, `sesame-mobile`, which links `sesame-core` from the desktop repository and exposes it to Kotlin through UniFFI. The app currently shows one screen with the core API version. It is licensed under AGPL-3.0-or-later.

## Prerequisites

The build runs on Linux x86_64 and needs three things, which `scripts/env.sh` looks for under `$SESAME_ANDROID_TOOLS` (default `~/.local/share/sesame-android`) and `$ANDROID_HOME` (default `~/Android/Sdk`).

- JDK 21 in `$SESAME_ANDROID_TOOLS/jdk-21`.
- Rust through rustup with `RUSTUP_HOME` at `$SESAME_ANDROID_TOOLS/rustup` and `CARGO_HOME` at `$SESAME_ANDROID_TOOLS/cargo`. The toolchain, components and Android targets come from `rust-toolchain.toml`.
- The Android SDK with the packages `platform-tools`, `platforms;android-36`, `platforms;android-37.0`, `build-tools;36.1.0`, `ndk;28.2.13676358`, `emulator` and `system-images;android-36;google_apis;x86_64`.

Gradle and Android tool caches go to `$SESAME_ANDROID_TOOLS/gradle-home` and `$SESAME_ANDROID_TOOLS/android-home` so they stay out of your home directory.

## Build and test

Run these from the repository root.

```sh
. scripts/env.sh
(cd rust && cargo fmt --check && cargo clippy --locked --all-targets -- -D warnings && cargo test --locked)
scripts/build-rust.sh
./gradlew assembleDebug assembleRelease lintDebug testDebugUnitTest
scripts/check-16k.sh app/build/outputs/apk/debug/app-debug.apk
scripts/check-16k.sh app/build/outputs/apk/release/app-release-unsigned.apk
```

`scripts/build-rust.sh` builds the release library for `arm64-v8a` and `x86_64` and generates the Kotlin bindings under `app/build/generated`. Gradle runs it before every build, so you only call it by hand to check the Rust side alone. `scripts/check-16k.sh` fails if a native library in the APK has a segment aligned below 16 KiB or if `zipalign` rejects the APK.

Gradle dependency verification is on. After you change a dependency, run `./gradlew --write-verification-metadata sha256 help assembleDebug assembleRelease lintDebug testDebugUnitTest` and commit the updated `gradle/verification-metadata.xml`.
