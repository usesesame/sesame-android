#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "usage: $0 <unsigned aab>" >&2
  exit 2
fi

in="$(realpath -e "$1")"
sort_bundle="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/sort-bundle.sh"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cd "$work"

mkdir files sorted-files
unzip -q "$in" -d files
(cd files && find . -type f -exec touch {} + && zip -q -X -r ../later.aab .)

"$sort_bundle" "$in" sorted.aab
unzip -Z1 sorted.aab | LC_ALL=C sort -c
"$sort_bundle" later.aab sorted-again.aab
cmp sorted.aab sorted-again.aab

unzip -q sorted.aab -d sorted-files
diff -r files sorted-files
echo "The bundle keeps every file and does not depend on their order or dates."
