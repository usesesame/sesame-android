#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <release folder> <version>" >&2
  exit 2
fi

folder="$1"
version="$2"
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/env.sh"
apksigner="$ANDROID_HOME/build-tools/36.1.0/apksigner"
APP_KEYSTORE="$(realpath -e "${APP_KEYSTORE:?set APP_KEYSTORE to the app keystore}")"
UPLOAD_KEYSTORE="$(realpath -e "${UPLOAD_KEYSTORE:?set UPLOAD_KEYSTORE to the Google Play upload keystore}")"
APP_CERT_SHA256="${APP_CERT_SHA256-8676acc320a57384d6a687046defcc86366b752399ca13e717e00ed0c399ee5d}"
UPLOAD_CERT_SHA256="${UPLOAD_CERT_SHA256-cae2256bc41cbc327ff7a31191103fd8d1485f6f5a60467320b8e3774edd9766}"

for name in APP_CERT_SHA256 UPLOAD_CERT_SHA256; do
  if ! [[ "${!name}" =~ ^[0-9a-f]{64}$ ]]; then
    echo "$name must be the lowercase SHA-256 of a certificate." >&2
    exit 1
  fi
done
if [ "$APP_CERT_SHA256" = "$UPLOAD_CERT_SHA256" ]; then
  echo "The app key and the upload key must be different keys." >&2
  exit 1
fi

only_key() {
  local aliases
  aliases="$(keytool -list -keystore "$1" -storepass:env "$2" | sed -n 's/, .*PrivateKeyEntry.*$//p')"
  if [ -z "$aliases" ] || [ "$(wc -l <<< "$aliases")" -ne 1 ]; then
    echo "$1 does not open with that password or does not hold exactly one key." >&2
    return 1
  fi
  printf '%s' "$aliases"
}

read -rsp "Password of the app key: " APP_KEYSTORE_PASSWORD && echo
export APP_KEYSTORE_PASSWORD
app_alias="$(only_key "$APP_KEYSTORE" APP_KEYSTORE_PASSWORD)"
read -rsp "Password of the upload key: " UPLOAD_KEYSTORE_PASSWORD && echo
export UPLOAD_KEYSTORE_PASSWORD
upload_alias="$(only_key "$UPLOAD_KEYSTORE" UPLOAD_KEYSTORE_PASSWORD)"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cd "$folder"
unsigned_apk="sesame-android-$version-unsigned.apk"
unsigned_aab="sesame-android-$version-unsigned.aab"
apk="sesame-android-$version.apk"
aab="sesame-android-$version.aab"

"$apksigner" sign --ks "$APP_KEYSTORE" --ks-key-alias "$app_alias" \
  --ks-pass env:APP_KEYSTORE_PASSWORD \
  --out "$apk" "$unsigned_apk"
"$apksigner" verify --print-certs "$apk" > "$work/apk-certs.txt"
apk_cert="$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$work/apk-certs.txt")"
if [ "$apk_cert" != "$APP_CERT_SHA256" ] || grep -q '^Signer #2' "$work/apk-certs.txt"; then
  echo "The APK is not signed by the pinned app key alone." >&2
  rm -f "$apk"
  exit 1
fi

cp "$unsigned_aab" "$aab"
jarsigner -keystore "$UPLOAD_KEYSTORE" -storepass:env UPLOAD_KEYSTORE_PASSWORD \
  "$aab" "$upload_alias" > /dev/null
jarsigner -verify "$aab" > "$work/aab-verify.txt"
keytool -printcert -jarfile "$aab" | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f' > "$work/aab-certs.txt"
if ! grep -q '^jar verified\.$' "$work/aab-verify.txt" || grep -q -i 'unsigned entries' "$work/aab-verify.txt" \
  || [ "$(wc -l < "$work/aab-certs.txt")" -ne 1 ] || [ "$(cat "$work/aab-certs.txt")" != "$UPLOAD_CERT_SHA256" ]; then
  echo "The bundle is not signed by the pinned upload key alone." >&2
  rm -f "$apk" "$aab"
  exit 1
fi

rm "$unsigned_apk" "$unsigned_aab"
sha256sum "$apk" > SHA256SUMS
echo "signed $apk with the app key and $aab with the upload key"
