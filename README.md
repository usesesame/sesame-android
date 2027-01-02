<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/hero-dark.png">
    <img src="docs/hero-light.png" alt="The Sesame logo and the words Sesame, in your pocket. Below them three phones with the vault list, the unlock screen and a saved login">
  </picture>
</h1>

<p align="center">
  <b>Your passwords on your own phone, even in airplane mode.</b><br>
  This is <a href="https://github.com/usesesame/sesame-desktop">Sesame</a> for 64-bit phones with Android 11 or newer.<br>
  You need no account and no connection.
</p>

<p align="center">
  <a href="#build-it"><b>Build it</b></a>
  &nbsp;·&nbsp;
  <a href="https://github.com/usesesame/sesame-desktop">Desktop app</a>
  &nbsp;·&nbsp;
  <a href="https://usesesame.app">Website</a>
  &nbsp;·&nbsp;
  <a href="CHANGELOG.md">What's new</a>
</p>

## A touch and you're in

- **Open it with your finger or your face,** on phones that support it. Your master
  password still works, and your recovery kit gets you back in if you forget it.
- **It fills logins for you** in apps and in browsers it knows, such as Chrome,
  Firefox, Edge, Brave and Samsung Internet.
- **It remembers the rest too.** Two-factor codes, cards, identities, notes,
  Wi-Fi passwords, SSH keys and documents.
- **It tells you what needs care.** Weak, reused and old passwords are in one
  list.
- **Bring what you have.** Import from Bitwarden, 1Password, LastPass, Proton
  Pass, Chrome and others.

## Phone and computer, in step

Turn on Sync, and your phone and your computer share one vault, through our
server or [your own](https://github.com/usesesame/sesame-server). The server holds
an encrypted copy that it can't read. When the phone joins, the synced vault
replaces what is on it. Sesame saves a copy in Backups first.

Rather keep everything offline? A backup from the phone opens in the desktop app. If
your vault holds passkeys, use desktop 0.10.0 or later.

## Not here yet

- The phone shows the passkeys in your vault, but it can't make new ones or sign in
  with them.
- There is no PIN unlock and no check for breached passwords.
- You can't set up PC link yet. No desktop release supports it.
- We have not tried fingerprint unlock and filling on many phones, so
  [tell us](https://github.com/usesesame/sesame-android/issues) if yours acts up.

## Build it

There is no public download yet, so for now you make your own. You need Linux on
x86_64, a C compiler, JDK 21, [rustup](https://rustup.rs) and the Android command
line tools with `ANDROID_HOME` set.

1. Tell the build where your JDK is, and install the Android packages. Change the
   JDK path if yours is somewhere else.

   ```sh
   mkdir -p ~/.local/share/sesame-android
   ln -s /usr/lib/jvm/java-21-openjdk-amd64 ~/.local/share/sesame-android/jdk-21
   . scripts/env.sh
   sdkmanager "platform-tools" "platforms;android-36" "platforms;android-37.0" \
     "build-tools;36.1.0" "ndk;28.2.13676358"
   ```

2. In the same terminal, build the app and put it on a connected phone.

   ```sh
   ./gradlew assembleDebug
   adb install app/build/outputs/apk/debug/app-debug.apk
   ```

The first build takes several minutes. Time for a coffee.

> [!IMPORTANT]
> Nobody independent has checked how safe this app is. Try it with made-up logins
> first, and keep a backup of anything real. Removing the app deletes its vault.

## Find your way

| You want to | Go to |
| --- | --- |
| Report a security problem | [Security](SECURITY.md) |
| Fix or improve something | [Contributing](CONTRIBUTING.md) |
| Build and sign a version | [Releasing](RELEASING.md) |
| See the rest of Sesame | [Desktop](https://github.com/usesesame/sesame-desktop), [Extension](https://github.com/usesesame/sesame-browser-extension), [Mail](https://github.com/usesesame/sesame-mail), [Server](https://github.com/usesesame/sesame-server) |

Sesame is free software under the [AGPL 3.0 or later](LICENSE). If you share your
own version,
[give it its own name](https://github.com/usesesame/sesame-desktop/blob/main/TRADEMARKS.md).
