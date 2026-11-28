#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 2 ]; then
  echo "usage: $0 <synctestserver binary> <cargo log>" >&2
  exit 2
fi

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/.." && pwd)"
server="$(readlink -f "$1")"
log="$(readlink -f "$(dirname "$2")")/$(basename "$2")"
. "$script_dir/env.sh"

work="$(mktemp -d)"
server_pid=""
cleanup() {
  if [ -n "$server_pid" ]; then kill "$server_pid" 2>/dev/null || true; fi
  rm -rf "$work"
}
trap cleanup EXIT

"$server" > "$work/server.log" 2>&1 &
server_pid=$!

url=""
key=""
for _ in $(seq 1 100); do
  url="$(sed -n 's/^URL=//p' "$work/server.log" | head -n 1)"
  key="$(sed -n 's/^KEY=//p' "$work/server.log" | head -n 1)"
  if [ -n "$url" ] && [ -n "$key" ]; then break; fi
  if ! kill -0 "$server_pid" 2>/dev/null; then break; fi
  sleep 0.1
done
if [ -z "$url" ] || [ -z "$key" ]; then
  echo "the test server did not print URL= and KEY=" >&2
  cat "$work/server.log" >&2
  exit 1
fi

mkdir -p "$work/e2e"
cd "$repo_root/rust"
SESAME_SYNC_E2E_URL="$url" SESAME_SYNC_E2E_KEY="$key" SESAME_SYNC_E2E_WORK="$work/e2e" \
  cargo test --locked -p sesame-mobile --features e2e --test sync_e2e -- --include-ignored --test-threads=1 2>&1 | tee "$log"
