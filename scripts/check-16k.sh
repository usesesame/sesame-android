#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "usage: $0 <apk>" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
. "$script_dir/env.sh"

apk="$(readlink -f "$1")"
llvm_readelf="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
zipalign="$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -n 1)zipalign"
work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT

unzip -q "$apk" 'lib/*' -d "$work_dir"

status=0
checked=0
for lib in "$work_dir"/lib/*/*.so; do
  [ -e "$lib" ] || continue
  checked=$((checked + 1))
  while read -r align; do
    if [ "$((align))" -lt $((0x4000)) ]; then
      echo "FAIL ${lib#"$work_dir"/}: LOAD alignment $align is below 0x4000"
      status=1
    fi
  done < <("$llvm_readelf" -lW "$lib" | awk '$1 == "LOAD" { print $NF }')
  echo "checked ${lib#"$work_dir"/}"
done

if [ "$checked" -eq 0 ]; then
  echo "FAIL no native libraries found in $apk"
  exit 1
fi

"$zipalign" -c -P 16 -v 4 "$apk" > "$work_dir/zipalign.log" || { tail -n 20 "$work_dir/zipalign.log"; status=1; }
tail -n 1 "$work_dir/zipalign.log"

exit "$status"
