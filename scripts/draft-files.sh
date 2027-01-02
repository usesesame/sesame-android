#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 7 ]; then
  echo "usage: $0 <build artifact> <version> <commit> <apk sha256> <aab sha256> <sbom sha256> <output folder>" >&2
  exit 2
fi

artifact="$(realpath -e "$1")"
version="$2"
mkdir "$7"
out="$(realpath -e "$7")"
cat > "$out/SHA256SUMS.unsigned" <<EOF
# commit $3
$4  sesame-android-$version-unsigned.apk
$5  sesame-android-$version-unsigned.aab
$6  sesame-android-$version.cdx.json
EOF
(cd "$artifact" && sha256sum --strict -c "$out/SHA256SUMS.unsigned")
cp "$artifact/sesame-android-$version.cdx.json" "$out"
