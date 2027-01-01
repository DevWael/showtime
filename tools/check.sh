#!/usr/bin/env bash
# Build, lint and test, trying again when Maven Central answers 429 (too many requests).
# Needs ANDROID_HOME. Extra arguments go to Gradle.
set -uo pipefail
cd "$(dirname "$0")/.."
log=$(mktemp)
for _ in $(seq 1 8); do
  ./gradlew assembleDebug lintDebug testDebugUnitTest --continue "$@" 2>&1 | tee "$log" && exit 0
  grep -q "429\|Too Many Requests" "$log" || exit 1
  sleep 30
done
exit 1
