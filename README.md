# Sesame Android

Sesame Android is an offline, writable vault app. It can create a vault, import items, search and edit records, generate passwords, show codes, and fill logins through Android Autofill. It also supports encrypted backups, recovery kits, document attachments, folders, tags, trash, history and an offline password checkup.

The optional PC link connects this phone to a Sesame desktop app on the same local network and fetches an encrypted copy of the desktop vault. The link uses the INTERNET permission so the two apps can reach each other on that network.

The Kotlin and Jetpack Compose app calls the Rust library `sesame-mobile` through UniFFI. The library links `sesame-core` from the desktop repository. The source stays local and is licensed under AGPL-3.0-or-later.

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

## Sign a release

`assembleRelease` produces an unsigned APK unless four Gradle properties are present: `sesameReleaseStoreFile`, `sesameReleaseStorePassword`, `sesameReleaseKeyAlias` and `sesameReleaseKeyPassword`. Add them to `~/.gradle/gradle.properties` or pass them with `-P` flags. The store file path may be absolute or relative to the `app` module. Keep the keystore and its passwords out of this repository. When all four properties are present, Gradle signs the release with that key. When any property is missing, the build still produces `app/build/outputs/apk/release/app-release-unsigned.apk`.

## CI and releases

`.github/workflows/ci.yml` runs on every pull request and on main. It runs the release script tests, the Rust gate, the Android Sync client against `cmd/synctestserver` from the server commit pinned in the workflow with `scripts/run-sync-e2e.sh`, and the Gradle gate from an empty Gradle cache with strict dependency verification. `scripts/check-test-results.mjs` fails a job when any test failed, was ignored, filtered out or skipped. The `advisories` job checks `rust/Cargo.lock` with cargo-audit and the release runtime classpath against OSV. After the Gradle gate the `android` job boots an API 36 emulator with `scripts/start-test-emulator.sh` and runs `scripts/run-instrumented-tests.sh`, which runs the isolated suite without the PC link package and then `PcLinkKeystoreTest` in the `.pclinkvalidation` build. `PcLinkTransferTest` needs a desktop on the other end, so CI does not run it.

A pull request that leaves `rust`, `rust-toolchain.toml`, `scripts` and `.github` alone skips the Rust and Sync jobs. A run on main skips the Sync and device tests, because the pull request ran them, and saves the compiled Rust dependencies for later runs. A tag runs every job and compiles everything from an empty folder.

`.github/workflows/release.yml` runs when a `v*` tag is pushed. It refuses a tag that does not match `versionName` or whose commit is not on main, but that check lives in the tagged commit, so the required reviewer on the `android-release-signing` environment and a tag ruleset are what stop an edited workflow from reaching the key. It builds the unsigned APK and bundle with `scripts/build-release.sh`, builds them again from another path and stops if any byte differs, then signs them in the `android-release-signing` environment. `scripts/sign-release.sh` signs the APK with the app signing key and the bundle with the Play upload key, and refuses either file when its certificate is not the pinned one. The environment needs the secrets `SESAME_ANDROID_APP_KEYSTORE_BASE64`, `SESAME_ANDROID_APP_KEYSTORE_PASSWORD`, `SESAME_ANDROID_APP_KEY_ALIAS` and `SESAME_ANDROID_APP_KEY_PASSWORD`, the same four with `UPLOAD` in place of `APP`, and the variables `SESAME_ANDROID_APP_CERT_SHA256` and `SESAME_ANDROID_UPLOAD_CERT_SHA256`. The draft release holds the signed APK and bundle, the CycloneDX SBOM, `SHA256SUMS` and its Sigstore bundle, and the notes come from the matching section of CHANGELOG.md.

A build from a Git worktree records no commit in `META-INF/version-control-info.textproto`, so compare release bytes only between full clones.

## Isolated instrumented tests

Use the isolated debug build for device tests. Its application ID is `app.usesesame.passwords.journey`, and the test APK is `app.usesesame.passwords.journey.test`. Journey fixtures check the application ID before clearing their disposable vault data. They refuse to clear the normal `app.usesesame.passwords` package.

`scripts/run-instrumented-tests.sh DEVICE_SERIAL` runs the same two passes as CI, names each failed test and fails when any test fails or is skipped.

Replace `DEVICE_SERIAL` with the target device serial. These commands install both isolated APKs and the Example Login test app, then run the instrumented suite. The provider tests temporarily change the selected autofill service and restore its previous value afterward.

```sh
source scripts/env.sh && ./gradlew -PsesameIsolatedTest=true :app:assembleDebug :app:assembleDebugAndroidTest :filltarget:assembleDebug
source scripts/env.sh && adb -s DEVICE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
source scripts/env.sh && adb -s DEVICE_SERIAL install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
source scripts/env.sh && adb -s DEVICE_SERIAL install -r filltarget/build/outputs/apk/debug/filltarget-debug.apk
source scripts/env.sh && adb -s DEVICE_SERIAL shell am instrument -w app.usesesame.passwords.journey.test/androidx.test.runner.AndroidJUnitRunner
```
