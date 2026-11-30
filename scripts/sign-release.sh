#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <release folder> <version>" >&2
  exit 2
fi

folder="$1"
version="$2"
apksigner="${APKSIGNER:?set APKSIGNER to the apksigner path}"

for name in APP_KEYSTORE APP_KEYSTORE_PASSWORD APP_KEY_ALIAS APP_KEY_PASSWORD APP_CERT_SHA256 \
  UPLOAD_KEYSTORE UPLOAD_KEYSTORE_PASSWORD UPLOAD_KEY_ALIAS UPLOAD_KEY_PASSWORD UPLOAD_CERT_SHA256; do
  if [ -z "${!name:-}" ]; then
    echo "$name is missing." >&2
    exit 1
  fi
done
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

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cd "$folder"
unsigned_apk="sesame-android-$version-unsigned.apk"
unsigned_aab="sesame-android-$version-unsigned.aab"
apk="sesame-android-$version.apk"
aab="sesame-android-$version.aab"

"$apksigner" sign --ks "$APP_KEYSTORE" --ks-key-alias "$APP_KEY_ALIAS" \
  --ks-pass env:APP_KEYSTORE_PASSWORD --key-pass env:APP_KEY_PASSWORD \
  --out "$apk" "$unsigned_apk"
"$apksigner" verify --print-certs "$apk" > "$work/apk-certs.txt"
apk_cert="$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' "$work/apk-certs.txt")"
if [ "$apk_cert" != "$APP_CERT_SHA256" ] || grep -q '^Signer #2' "$work/apk-certs.txt"; then
  echo "The APK is not signed by the pinned app key alone." >&2
  rm -f "$apk"
  exit 1
fi

cp "$unsigned_aab" "$aab"
jarsigner -keystore "$UPLOAD_KEYSTORE" -storepass:env UPLOAD_KEYSTORE_PASSWORD -keypass:env UPLOAD_KEY_PASSWORD \
  "$aab" "$UPLOAD_KEY_ALIAS" > /dev/null
jarsigner -verify "$aab" > "$work/aab-verify.txt"
keytool -printcert -jarfile "$aab" | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f' > "$work/aab-certs.txt"
if ! grep -q '^jar verified\.$' "$work/aab-verify.txt" || grep -q -i 'unsigned entries' "$work/aab-verify.txt" \
  || [ "$(wc -l < "$work/aab-certs.txt")" -ne 1 ] || [ "$(cat "$work/aab-certs.txt")" != "$UPLOAD_CERT_SHA256" ]; then
  echo "The bundle is not signed by the pinned upload key alone." >&2
  rm -f "$apk" "$aab"
  exit 1
fi

rm "$unsigned_apk" "$unsigned_aab"
echo "signed $apk with the app key and $aab with the upload key"
