# Sesame for Android

Sesame is a password manager that keeps your vault on your own phone. You don't
need an account or a connection.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screens-dark.png">
  <img src="docs/screens-light.png" alt="The unlock screen, the vault list, a saved login and the password checkup in Sesame for Android">
</picture>

The app is in a small closed test on Google Play. Everyone else has to build it
for now. Nobody independent has reviewed it yet, so don't keep your only copy of
important passwords in it.

## What it does

- Saves logins, cards, identities, notes, Wi-Fi passwords, SSH keys, software
  licences and documents.
- Fills logins in apps and in browsers such as Chrome, Firefox, Edge, Brave and
  Samsung Internet.
- Unlocks with your master password, your fingerprint or your face. A recovery
  kit opens it if you forget the password.
- Shows two-factor codes, generates passwords and finds weak, reused and old
  ones.
- Imports from Bitwarden, 1Password, LastPass, Proton Pass, Chrome and others.
- Makes encrypted backups that the desktop app can open too.
- Syncs with the desktop app if you turn it on, through the Sesame service or
  your own server.

## What is missing

- It shows passkeys from the desktop, but can't create or use them yet.
- It has no PIN unlock and no check for breached passwords.
- PC link, which copies a vault over your home network, needs a desktop release
  that supports it. There is none yet.
- The tests run on an emulator. Fingerprint unlock and filling have not been
  tried on many real phones yet.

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

## Read more

- [Contributing](CONTRIBUTING.md): where things are, the tests and the rules.
- [Releasing](RELEASING.md): how a version is built and signed.
- [Security](SECURITY.md): how to report a problem.

The [desktop app](https://github.com/usesesame/sesame-desktop), the
[browser extension](https://github.com/usesesame/sesame-browser-extension), the
[server](https://github.com/usesesame/sesame-server) and the
[website](https://github.com/usesesame/sesame-website) have their own
repositories.

## Licence

Sesame is free software under the [AGPL 3.0 or later](LICENSE). If you share a
changed version, the
[trademark policy](https://github.com/usesesame/sesame-desktop/blob/main/TRADEMARKS.md)
says what to rename.
