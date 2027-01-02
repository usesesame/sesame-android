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
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

make_key() {
  keytool -genkeypair -keystore "$work/${3:-$1}.p12" -storetype PKCS12 -storepass "$2" \
    -alias "$1" -keyalg RSA -keysize 2048 -validity 400 -dname "CN=Fictional $1" > /dev/null 2>&1
  keytool -list -v -keystore "$work/${3:-$1}.p12" -storepass "$2" -alias "$1" \
    | sed -n 's/^[[:space:]]*SHA256: //p' | tr -d ':' | tr 'A-F' 'a-f'
}

app_cert="$(make_key app fictional-pass)"
upload_cert="$(make_key upload fictional-pass-2)"
other_cert="$(make_key other fictional-pass)"

fresh() {
  rm -rf "$work/release"
  mkdir "$work/release"
  cp "$apk_in" "$work/release/sesame-android-0.0.0-unsigned.apk"
  cp "$aab_in" "$work/release/sesame-android-0.0.0-unsigned.aab"
}

sign() {
  printf '%s\n%s\n' "$app_password" "$upload_password" \
    | APP_KEYSTORE="$work/app.p12" UPLOAD_KEYSTORE="$work/upload.p12" \
      "$@" "$script_dir/sign-release.sh" "$work/release" 0.0.0 > "$work/out.txt" 2>&1
}

app_password=fictional-pass
upload_password=fictional-pass-2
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
  || [ -e "$work/release/sesame-android-0.0.0-unsigned.apk" ] || ! (cd "$work/release" && sha256sum -c --quiet SHA256SUMS); then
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
expect fail "the real certificates with other keys" env
expect fail "a missing keystore" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert" UPLOAD_KEYSTORE="$work/none.p12"
if grep -rq "$app_password" "$work/out.txt"; then
  echo "FAIL a password was printed"
  failures=$((failures + 1))
fi
app_password=fictional-wrong
expect fail "a wrong password" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert"
app_password=fictional-pass
make_key second "$app_password" app > /dev/null
expect fail "a keystore with two keys" env APP_CERT_SHA256="$app_cert" UPLOAD_CERT_SHA256="$upload_cert"

if [ "$failures" -ne 0 ]; then
  echo "$failures signing checks failed"
  exit 1
fi
echo "all signing checks passed"
