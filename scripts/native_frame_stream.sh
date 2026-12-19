#!/usr/bin/env bash
# Host Linux only. No Android SDK, Gradle invocation, network traffic or device data.
set -euo pipefail
cd "$(dirname "$0")/.."
if [[ $# -gt 1 || ( $# -eq 1 && $1 != --verify-only ) ]]; then
    echo "Usage: bash scripts/native_frame_stream.sh [--verify-only]" >&2
    exit 2
fi
: "${JAVA_HOME:?Set JAVA_HOME to a Linux JDK 17 installation}"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
java="$JAVA_HOME/bin/java"
{
    uname -sm
    rustc --version
    gcc --version | head -n 1
    "$java" -version
    kotlinc -version
    rustc --edition=2021 --test tools/native-frame/pipeline.rs -o "$out/frame-tests"
    "$out/frame-tests"
    rustc --edition=2021 -O -C relocation-model=pic --crate-type staticlib \
        tools/native-frame/pipeline.rs -o "$out/libframe.a"
    gcc -std=c11 -O2 -Wall -Wextra -Werror -fPIC -shared \
        -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
        tools/native-frame/bridge.c "$out/libframe.a" \
        -Wl,-z,defs -Wl,-z,noexecstack -ldl -lpthread -lm -lrt -lutil -o "$out/libframeprobe.so"
    kotlinc -jvm-target 17 -include-runtime \
        core/src/main/kotlin/myicsee/core/HevcRtp.kt \
        core/src/test/kotlin/myicsee/core/HevcFrameProbe.kt \
        tools/native-frame/StreamComparison.kt -d "$out/probe.jar"
    jvm=("$java" -Xms192m -Xmx192m -XX:ActiveProcessorCount=2 -XX:+UseSerialGC -cp "$out/probe.jar")
    for test in HevcFrameProbeKt StreamComparisonKt; do
        "${jvm[@]}" -Xcheck:jni "myicsee.core.$test" "$out/libframeprobe.so" --verify-only
    done
} >&2
if (( $# == 0 )); then
    "${jvm[@]}" myicsee.core.StreamComparisonKt "$out/libframeprobe.so"
fi
