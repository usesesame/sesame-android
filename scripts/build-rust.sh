#!/usr/bin/env bash
set -euo pipefail

script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo_root="$(cd "$script_dir/.." && pwd)"
. "$script_dir/env.sh"

api_level=30
llvm_bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
jni_out="$repo_root/app/build/generated/rustJniLibs"
kotlin_out="$repo_root/app/build/generated/uniffi/kotlin"

cd "$repo_root/rust"

export CARGO_ENCODED_RUSTFLAGS="--remap-path-prefix=$CARGO_HOME=/cargo"$'\x1f'"--remap-path-prefix=$repo_root=/sesame-android"

build_target() {
  local triple="$1" abi="$2"
  local env_triple="${triple//-/_}"
  local upper_triple
  upper_triple="$(printf '%s' "$env_triple" | tr '[:lower:]' '[:upper:]')"
  local clang="$llvm_bin/${triple}${api_level}-clang"

  export "CARGO_TARGET_${upper_triple}_LINKER=$clang"
  export "CC_${env_triple}=$clang"
  export "AR_${env_triple}=$llvm_bin/llvm-ar"

  cargo build -p sesame-mobile --release --locked --target "$triple"
  mkdir -p "$jni_out/$abi"
  cp "target/$triple/release/libsesame_mobile.so" "$jni_out/$abi/libsesame_mobile.so"
}

rm -rf "$jni_out" "$kotlin_out"
build_target aarch64-linux-android arm64-v8a
build_target x86_64-linux-android x86_64

cargo build -p sesame-mobile --locked
mkdir -p "$kotlin_out"
cargo run --locked -p uniffi-bindgen -- generate \
  --library target/debug/libsesame_mobile.so \
  --language kotlin \
  --no-format \
  --out-dir "$kotlin_out"
