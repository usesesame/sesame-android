#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C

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

tag_is_signed_commit() {
  [ "$(gh api "repos/$repo/commits/tags/$tag" --jq .sha)" = "$commit" ]
}

[ "$(gh api "repos/$repo/immutable-releases" --jq .enabled)" = true ] \
  || stop "Turn on release immutability in the settings of the repository first. Nothing was uploaded."
tag_is_signed_commit || stop "$tag does not point at commit $commit. Nothing was uploaded."
release="$(gh api --paginate "repos/$repo/releases?per_page=100" --jq ".[] | select(.tag_name == \"$tag\") | \"\(.id) \(.draft)\"")"
[[ "$release" =~ ^[0-9]+\ true$ ]] || stop "GitHub does not hold exactly one release for $tag that is still a draft. Nothing was uploaded."
release="repos/$repo/releases/${release% true}"

cd "$folder/signed"
digests="$(sha256sum "$apk" SHA256SUMS "../github/$sbom" ../github/SHA256SUMS.unsigned ../github/SHA256SUMS.unsigned.sigstore.json)"
[ "$(cat SHA256SUMS)" = "# commit $commit"$'\n'"${digests%%$'\n'*}" ] \
  || stop "The signed APK changed after it was signed. Nothing was uploaded."
expected="$(echo "draft true $tag" && sed -E 's#^([0-9a-f]{64})  (.*/)?(.*)$#\3 sha256:\1#' <<< "$digests" | sort)"

gh release upload "$tag" --repo "$repo" --clobber "$apk" SHA256SUMS
found="$(gh api "$release" --jq '"draft \(.draft) \(.tag_name)", (.assets | sort_by(.name)[] | "\(.name) \(.digest)")')"
if [ "$found" != "$expected" ]; then
  diff <(echo "$expected") <(echo "$found") >&2 || true
  stop "The draft does not hold exactly the expected files. Nothing was published."
fi
tag_is_signed_commit || stop "$tag moved during the upload. Nothing was published."

gh api --method PATCH "$release" -F draft=false --silent
gh release verify-asset "$tag" "$apk" --repo "$repo" \
  || stop "$tag is published, but GitHub has not confirmed the APK. Run this again in a minute: gh release verify-asset $tag $folder/signed/$apk --repo $repo"
