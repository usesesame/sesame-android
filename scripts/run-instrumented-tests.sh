#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "usage: $0 <device serial>" >&2
  exit 2
fi
serial="$1"

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/.." && pwd)"
. "$script_dir/env.sh"
cd "$repo_root"

if [ "$(adb -s "$serial" get-state 2>/dev/null)" != device ]; then
  echo "$serial is not a connected device" >&2
  exit 1
fi

connected="app/build/outputs/androidTest-results/connected/debug"
collected="app/build/outputs/instrumented"
rm -rf "$connected" "$collected"
mkdir -p "$collected"
gradle=(./gradlew --no-daemon --dependency-verification strict)
runner="-Pandroid.testInstrumentationRunnerArguments"

"${gradle[@]}" -PsesameIsolatedTest=true :filltarget:assembleDebug
adb -s "$serial" install -r filltarget/build/outputs/apk/debug/filltarget-debug.apk

status=0
run_pass() {
  local name="$1"
  shift
  rm -rf "$connected"
  ANDROID_SERIAL="$serial" "${gradle[@]}" "$@" :app:connectedDebugAndroidTest || status=1
  if [ -d "$connected" ]; then
    cp -R "$connected" "$collected/$name"
  else
    mkdir -p "$collected/$name"
  fi
}

run_pass isolated -PsesameIsolatedTest=true "$runner.notPackage=app.usesesame.android.pclink"
run_pass pclink-keystore -PsesamePcLinkTest=true "$runner.class=app.usesesame.android.pclink.PcLinkKeystoreTest"

node scripts/check-test-results.mjs --junit "$collected/isolated" --junit "$collected/pclink-keystore" || status=1
exit "$status"
