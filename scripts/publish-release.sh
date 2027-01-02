#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <release folder> <version>" >&2
  exit 2
fi

stop() {
  echo "$1" >&2
  exit 1
}

folder="$(realpath -e "$1")"
version="$2"
tag="v$version"
repo=usesesame/sesame-android
apk="sesame-android-$version.apk"
sbom="sesame-android-$version.cdx.json"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
commit="$(git rev-parse HEAD)"

[ "$(gh api "repos/$repo/immutable-releases" --jq .enabled)" = true ] \
  || stop "Turn on release immutability in the settings of the repository first. Nothing was uploaded."
[ "$(gh api "repos/$repo/commits/tags/$tag" --jq .sha)" = "$commit" ] \
  || stop "$tag does not point at commit $commit. Nothing was uploaded."
cd "$folder/signed"
{ echo "# commit $commit"; sha256sum "$apk"; } | cmp -s - SHA256SUMS \
  || stop "The signed APK changed after it was signed. Nothing was uploaded."

gh release upload "$tag" --repo "$repo" --clobber "$apk" SHA256SUMS
expected="$(
  echo "draft true"
  cd ../github
  sha256sum "../signed/$apk" ../signed/SHA256SUMS "$sbom" SHA256SUMS.unsigned SHA256SUMS.unsigned.sigstore.json \
    | sed -E 's#^([0-9a-f]{64})  (.*/)?(.*)$#\3 sha256:\1#' | sort
)"
found="$(gh api "repos/$repo/releases" \
  --jq ".[] | select(.tag_name == \"$tag\") | \"draft \(.draft)\", (.assets | sort_by(.name)[] | \"\(.name) \(.digest)\")")"
if [ "$found" != "$expected" ]; then
  diff <(echo "$expected") <(echo "$found") >&2 || true
  stop "The draft does not hold exactly the expected files. Nothing was published."
fi

gh release edit "$tag" --repo "$repo" --draft=false
gh release verify-asset "$tag" "$apk" --repo "$repo" \
  || stop "$tag is published, but GitHub has not confirmed the APK. Run this again in a minute: gh release verify-asset $tag $folder/signed/$apk --repo $repo"
