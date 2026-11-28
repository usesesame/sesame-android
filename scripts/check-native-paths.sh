#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "usage: $0 <apk>" >&2
  exit 2
fi

apk="$(readlink -f "$1")"
work_dir="$(mktemp -d)"
trap 'rm -rf "$work_dir"' EXIT

unzip -q "$apk" 'lib/*/libsesame_mobile.so' -d "$work_dir"

status=0
checked=0
for lib in "$work_dir"/lib/*/libsesame_mobile.so; do
  [ -e "$lib" ] || continue
  checked=$((checked + 1))
  found="$(LC_ALL=C grep -a -o -E '(/home/|/Users/|/root/|/tmp/|[A-Za-z]:\\Users\\)[[:print:]]{0,60}' "$lib" | sort -u | head -n 5 || true)"
  if [ -n "$found" ]; then
    echo "FAIL ${lib#"$work_dir"/} holds build machine paths:"
    printf '%s\n' "$found" | sed 's/^/  /'
    status=1
  else
    echo "checked ${lib#"$work_dir"/}"
  fi
done

if [ "$checked" -eq 0 ]; then
  echo "FAIL no libsesame_mobile.so found in $apk"
  exit 1
fi

exit "$status"
