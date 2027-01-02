# Releasing Sesame for Android

GitHub builds a release and drafts it. The signing keys stay on the owner's
computer, so GitHub never holds them. The release is not public until the draft is
published, but the tag and the files built by the workflow are. After that nobody
can change the files of the release.

## Before the first release

Three things have to be set once in the settings of the repository on GitHub.

1. Turn on release immutability under General, Releases. GitHub then locks the
   files and the tag of every release when it is published. Releases published
   earlier stay changeable, so this has to be on first.
2. Create the environment `android-release` with the owner as required reviewer.
   It holds no secrets. Without this step GitHub creates it on the first run and
   waits for nobody.
3. Add a tag ruleset for `v*` that lets only the owner create, move or delete
   these tags.

## Make a release

The commands use version 1.2.3 as the example.

1. Set `versionName` and raise `versionCode` in `app/build.gradle.kts`.
2. Add a section for the version to [CHANGELOG.md](CHANGELOG.md). It becomes the
   release notes.
3. Merge both to main. Write down the full commit you approved there and tag it
   `v1.2.3`.
4. GitHub builds it twice and then waits for you. Approve the draft only when the
   run shows the same commit.
5. Make a fresh clone on the computer with the keys and take the commit you wrote
   down, not the tag. Do this before you run anything from the clone.

   ```sh
   mkdir ~/sesame-1.2.3
   git clone https://github.com/usesesame/sesame-android ~/sesame-1.2.3/source
   cd ~/sesame-1.2.3/source
   git switch --detach COMMIT
   git rev-parse HEAD 'v1.2.3^{commit}'
   git merge-base --is-ancestor HEAD origin/main && echo "on main"
   ```

   The first two lines have to be the same commit, and the last has to say
   `on main`. If not, stop and find out who moved the tag.
6. Build it and download the draft.

   ```sh
   scripts/build-release.sh ~/sesame-1.2.3/build
   gh release download v1.2.3 --repo usesesame/sesame-android --dir ~/sesame-1.2.3/github
   ```
7. Sign. The script first compares your build with GitHub's checksums. Then it
   asks for both passwords and shows nothing while you type.

   ```sh
   APP_KEYSTORE=path/to/app.p12 UPLOAD_KEYSTORE=path/to/upload.p12 scripts/sign-release.sh ~/sesame-1.2.3 1.2.3
   ```
8. Install the APK from `~/sesame-1.2.3/signed` on a real phone and try it.
9. Publish. This can't be undone.

   ```sh
   scripts/publish-release.sh ~/sesame-1.2.3 1.2.3
   ```
10. Upload the bundle from `~/sesame-1.2.3/signed` to Google Play.

## What the scripts and the workflow check

`.github/workflows/release.yml` stops when the tag does not match `versionName`,
when its commit is not on main or when the changelog has no section for it. It
runs every check in CI again and builds with `scripts/build-release.sh` in two
different folders. It stops if a single byte differs. The draft holds the list of
libraries inside, the commit with the checksums of the unsigned files, and a
Sigstore signature of those checksums.

`scripts/sign-release.sh` needs an unchanged checkout of a commit on main. It
compares private copies of your build with GitHub's checksums and signs those
copies, the APK with the app key and the bundle with the Google Play upload key.
It knows the certificates of both keys and refuses any other key. The folder
`signed` appears only when everything passed, and the script never replaces it.

`scripts/publish-release.sh` stops when release immutability is off, when the tag
moved, when the APK changed after signing or when GitHub does not hold exactly one
draft for the tag. It uploads the APK and its checksum and publishes only if the
draft then holds exactly the expected files and the tag is still in place. At the end
it asks GitHub to confirm the published APK.

## Check a download

The certificate inside the APK shows that it comes from us. This command has to
show one signer with the SHA-256 digest
`4ffebdfeb89a68d64af8aae7de020462315d3cf23f4c0abcef953f7d67d4a86c`. The program
is part of the Android SDK.

```sh
"$ANDROID_HOME/build-tools/36.1.0/apksigner" verify --print-certs sesame-android-1.2.3.apk
```

GitHub can confirm that the file is the one published in the release.

```sh
gh release verify-asset v1.2.3 sesame-android-1.2.3.apk --repo usesesame/sesame-android
```

The Sigstore signature covers the unsigned files and the commit they were built
from. It does not cover the signed APK.

```sh
cosign verify-blob SHA256SUMS.unsigned --bundle SHA256SUMS.unsigned.sigstore.json \
  --certificate-identity https://github.com/usesesame/sesame-android/.github/workflows/release.yml@refs/tags/v1.2.3 \
  --certificate-oidc-issuer https://token.actions.githubusercontent.com
```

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
