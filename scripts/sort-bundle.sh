#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <unsigned aab> <sorted aab>" >&2
  exit 2
fi

in="$(realpath -e "$1")"
out="$(realpath "$2")"
. "$(dirname "${BASH_SOURCE[0]}")/env.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

mkdir "$work/files"
cd "$work/files"
unzip -q "$in"
find . -type f -printf '%P\n' | LC_ALL=C sort > "$work/names"
jar --create --no-manifest --date=1980-01-01T00:00:02Z --file "$work/sorted.aab" "@$work/names"
mv "$work/sorted.aab" "$out"
