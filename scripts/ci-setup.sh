#!/usr/bin/env bash
set -euo pipefail

: "${RUNNER_TEMP:?run this on a GitHub Actions runner}"
: "${GITHUB_ENV:?run this on a GitHub Actions runner}"
: "${JAVA_HOME_21_X64:?the runner has no JDK 21}"
: "${ANDROID_HOME:?the runner has no Android SDK}"

repo_root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
tools="${SESAME_CI_TOOLS:-$RUNNER_TEMP/sesame-android-tools}"
mkdir -p "$tools"
ln -sfn "$JAVA_HOME_21_X64" "$tools/jdk-21"
echo "SESAME_ANDROID_TOOLS=$tools" >> "$GITHUB_ENV"
export SESAME_ANDROID_TOOLS="$tools"
. "$repo_root/scripts/env.sh"

wrapper_version="$(sed -n 's#^distributionUrl=.*/gradle-\([0-9.]*\)-bin\.zip$#\1#p' "$repo_root/gradle/wrapper/gradle-wrapper.properties")"
test -n "$wrapper_version"
published="$(curl -fsSL "https://services.gradle.org/distributions/gradle-$wrapper_version-wrapper.jar.sha256")"
actual="$(sha256sum "$repo_root/gradle/wrapper/gradle-wrapper.jar" | cut -d' ' -f1)"
if [ "$published" != "$actual" ]; then
  echo "gradle-wrapper.jar does not match the jar Gradle publishes for $wrapper_version" >&2
  exit 1
fi

sdkmanager --licenses < <(yes) > /dev/null
sdkmanager --install \
  "platform-tools" \
  "platforms;android-36" \
  "platforms;android-37.0" \
  "build-tools;36.1.0" \
  "ndk;28.2.13676358" > /dev/null

cd "$repo_root"
rustup toolchain install
channel="$(sed -n 's/^channel = "\(.*\)"$/\1/p' rust-toolchain.toml)"
rustc --version | grep -q "^rustc $channel "
cargo --version
java -version 2>&1 | head -n 1
