#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <unsigned apk> <unsigned aab>" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
apk_in="$(readlink -f "$1")"
aab_in="$(readlink -f "$2")"
. "$script_dir/env.sh"
export APKSIGNER="$ANDROID_HOME/build-tools/36.1.0/apksigner"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

make_key() {
  keytool -genkeypair -keystore "$work/$1.p12" -storetype PKCS12 -storepass fictional-pass -keypass fictional-pass \
    -alias "$1" -keyalg RSA -keysize 2048 -validity 400 -dname "CN=Fictional $1" > /dev/null 2>&1
  keytool -list -v -keystore "$work/$1.p12" -storepass fictional-pass -alias "$1" \
    | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f'
}

app_cert="$(make_key app)"
upload_cert="$(make_key upload)"
other_cert="$(make_key other)"

fresh() {
  rm -rf "$work/release"
  mkdir "$work/release"
  cp "$apk_in" "$work/release/sesame-android-0.0.0-unsigned.apk"
  cp "$aab_in" "$work/release/sesame-android-0.0.0-unsigned.aab"
}

sign() {
  APP_KEYSTORE="$work/app.p12" APP_KEYSTORE_PASSWORD=fictional-pass APP_KEY_ALIAS=app APP_KEY_PASSWORD=fictional-pass \
    UPLOAD_KEYSTORE="$work/upload.p12" UPLOAD_KEYSTORE_PASSWORD=fictional-pass UPLOAD_KEY_ALIAS=upload UPLOAD_KEY_PASSWORD=fictional-pass \
    "$@" "$script_dir/sign-release.sh" "$work/release" 0.0.0 > "$work/out.txt" 2>&1
}

failures=0
expect() {
  local want="$1" label="$2"
  shift 2
  fresh
  local got=0
  sign "$@" || got=$?
  if { [ "$want" = pass ] && [ "$got" -ne 0 ]; } || { [ "$want" = fail ] && [ "$got" -eq 0 ]; }; then
    echo "FAIL $label: exit $got"
    sed 's/^/  /' "$work/out.txt"
    failures=$((failures + 1))
  else
    echo "ok $label"
  fi
}

expect pass "both keys match their pins" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert"
if [ ! -f "$work/release/sesame-android-0.0.0.apk" ] || [ ! -f "$work/release/sesame-android-0.0.0.aab" ] \
  || [ -e "$work/release/sesame-android-0.0.0-unsigned.apk" ]; then
  echo "FAIL the signed files are not where the release expects them"
  failures=$((failures + 1))
fi
expect fail "the APK pin names another key" env APP_CERT_SHA256="$other_cert" UPLOAD_CERT_SHA256="$upload_cert"
if [ -e "$work/release/sesame-android-0.0.0.apk" ]; then
  echo "FAIL a refused APK was left behind"
  failures=$((failures + 1))
fi
expect fail "the bundle pin names another key" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$other_cert"
expect fail "one key pinned for both" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$app_cert"
expect fail "a malformed pin" env APP_CERT_SHA256="ABC" UPLOAD_CERT_SHA256="$upload_cert"
expect fail "a missing secret" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert" UPLOAD_KEY_ALIAS=
expect fail "a wrong keystore password" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert" APP_KEYSTORE_PASSWORD=fictional-wrong

if [ "$failures" -ne 0 ]; then
  echo "$failures signing checks failed"
  exit 1
fi
echo "all signing checks passed"
