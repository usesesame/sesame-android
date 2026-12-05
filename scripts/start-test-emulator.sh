#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <even console port from 5554 to 5584> <emulator log>" >&2
  exit 2
fi
port="$1"
if ! [[ "$port" =~ ^55[5-8][02468]$ ]] || [ "$port" -lt 5554 ] || [ "$port" -gt 5584 ]; then
  echo "the console port must be an even number from 5554 to 5584" >&2
  exit 2
fi
log="$(readlink -f "$(dirname "$2")")/$(basename "$2")"

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$script_dir/env.sh"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"

if [ ! -e /dev/kvm ]; then
  echo "this machine has no /dev/kvm, so the emulator cannot run" >&2
  exit 1
fi
if [ -n "${GITHUB_ACTIONS:-}" ] && ! { [ -r /dev/kvm ] && [ -w /dev/kvm ]; }; then
  sudo chmod 0666 /dev/kvm
fi
if ! { [ -r /dev/kvm ] && [ -w /dev/kvm ]; }; then
  echo "the emulator needs read and write access to /dev/kvm" >&2
  exit 1
fi

image="system-images;android-36;google_apis;x86_64"
avd="sesame-instrumented-test"
serial="emulator-$port"
sdkmanager --install emulator "$image" "cmdline-tools;22.0" > /dev/null
echo no | "$ANDROID_HOME/cmdline-tools/22.0/bin/avdmanager" create avd --force --name "$avd" --package "$image" --device pixel_10 > /dev/null

if adb devices | grep -q "^$serial\b"; then
  echo "$serial is already running" >&2
  exit 1
fi
"$ANDROID_HOME/emulator/emulator" -avd "$avd" -port "$port" -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data \
  -gpu swiftshader_indirect -camera-back none -camera-front none > "$log" 2>&1 &
emulator_pid=$!

deadline=$((SECONDS + 600))
until [ "$(adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
  if ! kill -0 "$emulator_pid" 2>/dev/null; then
    echo "the emulator stopped before it booted" >&2
    tail -n 50 "$log" >&2
    exit 1
  fi
  if [ "$SECONDS" -gt "$deadline" ]; then
    echo "the emulator did not boot within 10 minutes" >&2
    tail -n 50 "$log" >&2
    exit 1
  fi
  sleep 5
done

if adb -s "$serial" shell pm list packages com.google.android.apps.messaging | grep -qx 'package:com.google.android.apps.messaging'; then
  adb -s "$serial" shell pm disable-user --user 0 com.google.android.apps.messaging > /dev/null
fi
adb -s "$serial" shell settings put global hide_error_dialogs 1
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb -s "$serial" shell settings put global "$setting" 0
done
adb -s "$serial" shell input keyevent 82
echo "$serial"
