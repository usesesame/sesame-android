#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "usage: $0 <output folder>" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/.." && pwd)"
out="$(mkdir -p "$1" && cd "$1" && pwd)"
. "$script_dir/env.sh"
cd "$repo_root"

version="$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' app/build.gradle.kts)"
test -n "$version"

./gradlew --no-daemon --dependency-verification strict clean assembleRelease bundleRelease

apk=app/build/outputs/apk/release/app-release-unsigned.apk
aab=app/build/outputs/bundle/release/app-release.aab
test -f "$apk"
test -f "$aab"
if unzip -l "$aab" | grep -q -E 'META-INF/.*\.(RSA|EC|DSA|SF)$'; then
  echo "the bundle is already signed, so a signing property reached this build" >&2
  exit 1
fi

scripts/check-16k.sh "$apk"
scripts/check-native-paths.sh "$apk"

cp "$apk" "$out/sesame-android-$version-unsigned.apk"
scripts/sort-bundle.sh "$aab" "$out/sesame-android-$version-unsigned.aab"
(cd "$out" && sha256sum "sesame-android-$version-unsigned.apk" "sesame-android-$version-unsigned.aab" > SHA256SUMS.unsigned)
cat "$out/SHA256SUMS.unsigned"
