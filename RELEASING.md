# Releasing Sesame for Android

A version tag builds, signs and drafts a release. Nothing is published until a
maintainer publishes the draft.

## Make a release

1. Set `versionName` and raise `versionCode` in `app/build.gradle.kts`.
2. Add a section for the version to [CHANGELOG.md](CHANGELOG.md). It becomes the
   release notes.
3. Merge both to main and tag that commit `v<version>`.
4. Approve the signing job when GitHub asks.
5. Install the signed APK from the draft on a real phone and try it before you
   publish the draft.

## What the workflow does

`.github/workflows/release.yml` stops when the tag does not match `versionName`,
when its commit is not on main or when the changelog has no section for it. It
runs every check in CI again and compiles everything from an empty folder.

It builds the unsigned APK and bundle with `scripts/build-release.sh`, builds them
again in another folder and stops if a single byte differs. Then
`scripts/sign-release.sh` signs the APK with the app key and the bundle with the
Google Play upload key, and refuses a file whose certificate is not the expected
one.

The draft holds the signed APK and bundle, a list of the libraries inside,
`SHA256SUMS` and its Sigstore bundle.

## What GitHub has to enforce

The checks above live in the tagged commit, so someone who can push a tag could
edit them. Two repository settings keep the keys safe:

- the `android-release-signing` environment, with a required reviewer
- a ruleset that limits who can create `v*` tags

The environment holds these secrets:

- `SESAME_ANDROID_APP_KEYSTORE_BASE64`
- `SESAME_ANDROID_APP_KEYSTORE_PASSWORD`
- `SESAME_ANDROID_APP_KEY_ALIAS`
- `SESAME_ANDROID_APP_KEY_PASSWORD`
- the same four with `UPLOAD` in place of `APP`

It also holds the variables `SESAME_ANDROID_APP_CERT_SHA256` and
`SESAME_ANDROID_UPLOAD_CERT_SHA256`.

## Check a build yourself

Run `scripts/build-release.sh OUTPUT_FOLDER` on the tagged commit in a full clone
and compare the unsigned files. A Git worktree leaves the commit out of the APK,
so its bytes differ.

`scripts/check-16k.sh APK` checks the 16 KiB page alignment that newer phones
need, and `scripts/check-native-paths.sh APK` checks that the native library
holds no paths from the build computer.

To sign a build with your own key, set the Gradle properties
`sesameReleaseStoreFile`, `sesameReleaseStorePassword`, `sesameReleaseKeyAlias`
and `sesameReleaseKeyPassword` in
`~/.local/share/sesame-android/gradle-home/gradle.properties`. Without all four,
`assembleRelease` leaves the APK unsigned.
