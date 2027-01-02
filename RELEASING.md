# Releasing Sesame for Android

GitHub builds a release and drafts it. The signing keys stay on the owner's
computer, so GitHub never holds them. Nothing is public until the draft is
published.

## Make a release

1. Set `versionName` and raise `versionCode` in `app/build.gradle.kts`.
2. Add a section for the version to [CHANGELOG.md](CHANGELOG.md). It becomes the
   release notes.
3. Merge both to main and tag that commit `v<version>`.
4. Wait for the draft release. Then build the same commit on the computer with the
   keys and compare it with GitHub's build. Use a full clone, not a Git worktree.

   ```sh
   git checkout v1.2.3
   scripts/build-release.sh ~/sesame-release
   cd ~/sesame-release
   gh release download v1.2.3 --repo usesesame/sesame-android --pattern SHA256SUMS.unsigned --output - | sha256sum -c -
   ```

   Both lines have to say `OK`. If not, stop and find out why.
5. Go back to the repository and sign. The script asks for both passwords and
   shows nothing while you type.

   ```sh
   APP_KEYSTORE=path/to/app.p12 UPLOAD_KEYSTORE=path/to/upload.p12 scripts/sign-release.sh ~/sesame-release 1.2.3
   ```
6. Install the signed APK on a real phone and try it.
7. Add the APK and its checksum to the draft and publish it. Upload the bundle to
   Google Play.

   ```sh
   cd ~/sesame-release
   gh release upload v1.2.3 --repo usesesame/sesame-android sesame-android-1.2.3.apk SHA256SUMS
   ```

## What the scripts and the workflow check

`.github/workflows/release.yml` stops when the tag does not match `versionName`,
when its commit is not on main or when the changelog has no section for it. It
runs every check in CI again and builds with `scripts/build-release.sh` in two
different folders. It stops if a single byte differs. The draft holds the list of
libraries inside and the checksums of the unsigned files.

`scripts/sign-release.sh` signs the APK with the app key and the bundle with the
Google Play upload key. It knows the certificates of both keys and refuses any
other key.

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
