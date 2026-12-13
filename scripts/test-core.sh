#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
kotlinc core/src/main/kotlin/myicsee/core/CameraCore.kt core/src/test/kotlin/myicsee/core/CoreTest.kt -include-runtime -d "$tmp/core-test.jar"
java -jar "$tmp/core-test.jar"
