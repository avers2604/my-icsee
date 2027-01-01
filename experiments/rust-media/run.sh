#!/usr/bin/env bash
set -euo pipefail

: "${JAVA_HOME:?Set JAVA_HOME to a JDK 17 installation}"
: "${MEDIA_CP:?Set MEDIA_CP to the app classes, core jar and Kotlin stdlib}"
src="$(cd "$(dirname "$0")" && pwd)"
work="$(mktemp -d /tmp/icsee-media.XXXXXXXX)"
trap 'rm -rf -- "$work"' EXIT
export TMPDIR="$work"

"$JAVA_HOME/bin/javac" -J-XX:ActiveProcessorCount=1 -J-Xmx96m -J-XX:+UseSerialGC \
    -proc:none -cp "$MEDIA_CP" -d "$work" -h "$work" "$src/MediaLab.java" "$src/CpuClock.java"
rustc --edition 2021 --crate-name media_kernels --crate-type cdylib \
    -C opt-level=3 -C codegen-units=1 -C panic=abort -C strip=symbols \
    -o "$work/libmedia_kernels.so" "$src/media.rs"
gcc -O3 -std=c11 -Wall -Wextra -Werror -fPIC -shared \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" -I"$work" \
    "$src/bridge.c" -L"$work" -lmedia_kernels -Wl,-rpath,'$ORIGIN' -Wl,-z,defs \
    -o "$work/libmedia_lab.so"
"$JAVA_HOME/bin/java" -XX:ActiveProcessorCount=1 -XX:+UseSerialGC \
    -XX:-TieredCompilation -XX:CICompilerCount=1 -XX:CompileThreshold=1000 \
    -Xbatch -Xms24m -Xmx64m -XX:ReservedCodeCacheSize=32m \
    -Djava.io.tmpdir="$work" -Djava.library.path="$work" \
    -cp "$work:$MEDIA_CP" MediaLab "$@"
