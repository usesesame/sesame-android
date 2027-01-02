# Contributing to Sesame for Android

Open an issue before you start on anything larger than a small fix, so that two
people don't change the same code in different directions. Keep a pull request to
one thing.

The vault format, its encryption and the Sync protocol belong to
[sesame-desktop](https://github.com/usesesame/sesame-desktop). Change them there
first, then update the pinned commit in `rust/sesame-mobile/Cargo.toml` here.

## Never commit secrets

Real vaults, exports from other password managers, passwords, recovery kits,
backup codes, account tokens, signing keys and screenshots that show any of them
stay out of the repository and out of pull requests. Tests use invented data.

If a secret reaches a branch, replace it. Amending the commit does not make it
private again.

## Set up

Follow [the build steps in the README](README.md#build-it). You also need Node.js
24 for the script tests.

`scripts/env.sh` sets the paths the build uses. It looks in `ANDROID_HOME`, or
`~/Android/Sdk` when that is not set, and in `SESAME_ANDROID_TOOLS`, or
`~/.local/share/sesame-android`. The Rust toolchain and the Gradle caches go into
the second folder and stay out of your home directory. Run `. scripts/env.sh`
once in each terminal.

## Where things are

- `app/` is the Android app, written in Kotlin with Jetpack Compose.
- `rust/sesame-mobile/` holds the vault, import and Sync code. It builds on
  `sesame-core` and `sesame-sync` from the desktop repository, so both apps read
  and write the same vaults. Kotlin calls it through UniFFI.
- `filltarget/` is a small sign-in app that the autofill tests fill.
- `scripts/` holds the build, test and release scripts.

## Run the tests

Run the ones near your change. A pull request runs all of them.

| You changed | Run |
| --- | --- |
| Kotlin code | `./gradlew lintDebug testDebugUnitTest` |
| Rust code | `cargo test --locked` in `rust/` |
| Any Rust file | `cargo fmt --check` and `cargo clippy --locked --all-targets -- -D warnings` in `rust/` |
| A script | `node --test 'scripts/*.test.mjs'` |
| Unlock, autofill, clipboard or a screen's layout | The device tests below |

The Rust tests take much longer without optimisation. Set
`CARGO_PROFILE_DEV_OPT_LEVEL=2` first, as CI does.

### Device tests

```sh
scripts/start-test-emulator.sh 5554 /tmp/emulator.log
scripts/run-instrumented-tests.sh emulator-5554
```

The first command needs a computer with `/dev/kvm`. You can give the second one
the serial of a connected phone instead. The tests install a separate copy of the
app named `app.usesesame.passwords.journey` and refuse to clear the vault of the
normal one. They change the selected autofill service while they run and put it
back afterwards.

`PcLinkTransferTest` needs a desktop on the other end, so neither this script nor
CI runs it.

### Sync tests

These run the Sync code against a real server. Build `synctestserver` in a
checkout of [sesame-server](https://github.com/usesesame/sesame-server), at the
commit named in `.github/workflows/ci.yml`, and pass its path.

```sh
go build -tags synctestserver -o /tmp/synctestserver ./cmd/synctestserver
scripts/run-sync-e2e.sh /tmp/synctestserver /tmp/sync-e2e.log
```

## Change a dependency

Gradle refuses a library whose checksum it does not know. After you change one,
run this and commit the new `gradle/verification-metadata.xml`. Check that only
the libraries you meant to change are in the diff.

```sh
./gradlew --write-verification-metadata sha256 help assembleDebug assembleRelease lintDebug testDebugUnitTest
```

The list of recognised browsers comes from Google's published list in
`scripts/privileged-browsers`. After you update that file and its checksum, run
`python3 scripts/generate-privileged-browsers.py`.

## Code and text

- Add a test that fails without your change.
- Never put a password, an item name, a website or a file path in an error or a
  log.
- Use the colours, spacing, type and motion in `theme/`, and look at the screen
  in light and dark. `PreviewGallery.kt` draws every screen with made-up data.
- App text is one or two short sentences. It says what happened and what to do
  next, and never promises more than the code does.

## What CI checks

`ci.yml` runs on every pull request with read-only access and no secrets. It runs
the script, Rust, Sync, Kotlin and device tests, checks the Rust and Gradle
libraries for known advisories, and fails when a test was skipped. A pull request
that leaves `rust`, `rust-toolchain.toml`, `scripts` and `.github` alone skips the
Rust and Sync jobs.
