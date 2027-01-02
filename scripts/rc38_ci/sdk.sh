#!/usr/bin/env bash
set -euo pipefail
export ANDROID_HOME="${ANDROID_HOME:-/usr/local/lib/android/sdk}"
echo "ANDROID_HOME=$ANDROID_HOME" >> "$GITHUB_ENV"
if [[ ! -x "$ANDROID_HOME/build-tools/35.0.0/apksigner" || ! -x "$ANDROID_HOME/build-tools/35.0.0/aapt" ]]; then
  sdkmanager=$(find "$ANDROID_HOME/cmdline-tools" -path "*/bin/sdkmanager" -type f | sort -V | tail -1)
  test -x "$sdkmanager"
  "$sdkmanager" "build-tools;35.0.0"
fi
