# Sesame for Android

Sesame is a password manager that keeps your vault on your own phone. You can
use it without an account and without a connection. Optional Sync keeps an
encrypted copy on a server you choose, so the phone and your computer can share
one vault.

This app is not released yet, so there is nothing to download and you have to
build it yourself. Nobody independent has reviewed it, so don't keep your only
copy of important passwords in it.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screens-dark.png">
  <img src="docs/screens-light.png" alt="The unlock screen, the vault list, a saved login and the password checkup in Sesame for Android">
</picture>

The [desktop app](https://github.com/usesesame/sesame-desktop), the
[browser extension](https://github.com/usesesame/sesame-browser-extension), the
[server](https://github.com/usesesame/sesame-server) and the
[website](https://github.com/usesesame/sesame-website) live in their own
repositories.

## What it does

- Keeps logins, cards, identities, secure notes, Wi-Fi networks, SSH keys,
  software licences, documents and records of your own design.
- Fills logins in apps and in browsers it recognises, such as Chrome, Firefox,
  Edge, Brave and Samsung Internet.
- Unlocks with your master password, a fingerprint or your face, and opens with
  a recovery kit if you forget the password.
- Shows one-time codes, generates passwords and finds weak, reused and old ones
  without a connection.
- Imports from Bitwarden, 1Password, LastPass, Proton Pass, Chrome and other
  managers.
- Makes encrypted backups in the same vault format as the desktop app.
- Syncs with the desktop app through the Sesame service or your own server.
  Sync is off until you turn it on.

## What is missing

- It shows passkeys you made on the desktop, but it can't create or use them yet.
- It has no PIN unlock and no check for breached passwords.
- PC link, which copies a vault over your home network, is in the app but no
  desktop release supports it yet.
- The tests run on an emulator. Fingerprint unlock and filling have not been
  tried across real phones yet.

## Build it

You need Linux on x86_64, a C compiler, JDK 21, [rustup](https://rustup.rs) and
the Android command line tools with `ANDROID_HOME` set. The app runs on Android
11 or newer.

Install the Android packages and tell the build where your JDK is. Change the
JDK path if yours is somewhere else.

```sh
sdkmanager "platform-tools" "platforms;android-36" "platforms;android-37.0" \
  "build-tools;36.1.0" "ndk;28.2.13676358"
mkdir -p ~/.local/share/sesame-android
ln -s /usr/lib/jvm/java-21-openjdk-amd64 ~/.local/share/sesame-android/jdk-21
```

Then build the app and install it on a connected phone.

```sh
. scripts/env.sh
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

The first build downloads its own Rust toolchain and compiles the vault code, so
it takes several minutes. Use a trial vault with made-up data, because removing
the app deletes its vault.

## Project structure

- `app/` is the Android app, written in Kotlin with Jetpack Compose.
- `rust/sesame-mobile/` holds the vault, import and Sync code. It builds on
  `sesame-core` and `sesame-sync` from the desktop repository, so both apps read
  and write the same vaults. Kotlin calls it through UniFFI.
- `filltarget/` is a small sign-in app that the autofill tests fill.
- `scripts/` holds the build, test and release scripts.

[CONTRIBUTING.md](CONTRIBUTING.md) explains the tests and the rules for changes,
and [RELEASING.md](RELEASING.md) explains how a version is built and signed.

## Licence and security

Sesame is licensed under the
[GNU Affero General Public License v3.0 or later](LICENSE). A modified build
can't present itself as official Sesame, and the
[trademark policy](https://github.com/usesesame/sesame-desktop/blob/main/TRADEMARKS.md)
says what it must rename.

Report security problems through [SECURITY.md](SECURITY.md), not a public issue,
and use made-up data in examples, screenshots and bug reports.
