#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <release folder> <version>" >&2
  exit 2
fi

readonly app_cert=8676acc320a57384d6a687046defcc86366b752399ca13e717e00ed0c399ee5d
readonly upload_cert=cae2256bc41cbc327ff7a31191103fd8d1485f6f5a60467320b8e3774edd9766

stop() {
  echo "$1" >&2
  exit 1
}

folder="$(realpath -e "$1")"
version="$2"
app_keystore="$(realpath -e "${APP_KEYSTORE:?set APP_KEYSTORE to the app keystore}")"
upload_keystore="$(realpath -e "${UPLOAD_KEYSTORE:?set UPLOAD_KEYSTORE to the Google Play upload keystore}")"
cd "$(dirname "${BASH_SOURCE[0]}")/.."
. scripts/env.sh
apksigner="$ANDROID_HOME/build-tools/36.1.0/apksigner"
unsigned_apk="sesame-android-$version-unsigned.apk"
unsigned_aab="sesame-android-$version-unsigned.aab"
sbom="sesame-android-$version.cdx.json"
apk="sesame-android-$version.apk"
aab="sesame-android-$version.aab"

[ ! -e "$folder/signed" ] || stop "$folder/signed already holds a finished release. Nothing was changed."
[ -z "$(git status --porcelain)" ] || stop "This checkout has changes. Start from a fresh clone."
git fetch --quiet origin main
git merge-base --is-ancestor HEAD FETCH_HEAD || stop "This commit is not on main."
commit="$(git rev-parse HEAD)"

work="$(mktemp -d "$folder/signing.XXXXXX")"
trap 'rm -rf "$work"' EXIT
trap 'exit 130' INT TERM HUP
mkdir "$work/signed"
cp "$folder/build/$unsigned_apk" "$folder/build/$unsigned_aab" "$folder/github/$sbom" "$folder/github/SHA256SUMS.unsigned" "$work"
cd "$work"
{ echo "# commit $commit"; sha256sum "$unsigned_apk" "$unsigned_aab" "$sbom"; } | cmp -s - SHA256SUMS.unsigned \
  || stop "This build is not the one GitHub made from commit $commit. Nothing was signed."

set +x
unset password
only_key() {
  local aliases
  aliases="$(printf '%s\n' "$2" | keytool -list -keystore "$1" -storepass:file /dev/stdin | sed -n 's/, .*PrivateKeyEntry.*$//p')" || true
  [[ -n "$aliases" && "$aliases" != *$'\n'* ]] || stop "$1 does not open with that password or does not hold exactly one key."
  printf '%s' "$aliases"
}

IFS= read -rsp "Password of the app key: " password && echo
alias="$(only_key "$app_keystore" "$password")"
printf '%s\n' "$password" | "$apksigner" sign --ks "$app_keystore" --ks-key-alias "$alias" \
  --ks-pass stdin --v4-signing-enabled false --out "signed/$apk" "$unsigned_apk"
unset password
signers="$("$apksigner" verify --print-certs "signed/$apk" | sed -n 's/^.* certificate SHA-256 digest: //p')"
[ "$signers" = "$app_cert" ] || stop "The APK is not signed by the app key alone."

IFS= read -rsp "Password of the upload key: " password && echo
alias="$(only_key "$upload_keystore" "$password")"
printf '%s\n' "$password" | jarsigner -keystore "$upload_keystore" -storepass:file /dev/stdin \
  -signedjar "signed/$aab" "$unsigned_aab" "$alias" > /dev/null
unset password
checked=0
jarsigner -verify -strict "signed/$aab" > /dev/null || checked=$?
[ "$((checked & 1))" = 0 ] || stop "The signature of the bundle does not match its files."
signers="$(keytool -printcert -jarfile "signed/$aab" | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f')"
[ "$signers" = "$upload_cert" ] || stop "The bundle is not signed by the upload key alone."
[ "$((checked & 16))" = 0 ] || stop "The bundle holds files that are not signed."

(cd signed && { echo "# commit $commit"; sha256sum "$apk"; } > SHA256SUMS)
mv -T signed "$folder/signed"
echo "The signed APK, its checksum and the bundle are in $folder/signed."
