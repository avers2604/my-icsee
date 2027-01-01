#!/usr/bin/env bash
# Linux host. --dex-check only validates the Android Java and Kotlin parts without a device.
set -euo pipefail
src="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$src/../.." && pwd)"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
: "${ANDROID_HOME:?Set ANDROID_HOME to the SDK root}"
: "${KOTLIN_STDLIB:?Set KOTLIN_STDLIB to kotlin-stdlib-2.0.21.jar}"
mode=${1:---dex-check}
[[ $mode == --dex-check || $mode == --build || $mode == --run ]] || exit 2
app=${APP_CLASSES:-"$root/app/build/tmp/kotlin-classes/preview"}
core=${CORE_JAR:-"$root/core/build/libs/core.jar"}
android="$ANDROID_HOME/platforms/android-35/android.jar"
work="$(mktemp -d)"
adb="$ANDROID_HOME/platform-tools/adb"
remote=""
cleanup() {
    if [[ $remote =~ ^/data/local/tmp/myicsee[.][A-Za-z0-9]+$ ]]; then
        "$adb" shell "rm -f '$remote/lab.jar' '$remote/libmedia_lab.so' && rmdir '$remote'" || true
    fi
    rm -rf -- "$work"
}
trap cleanup EXIT
mkdir "$work/classes"
"$JAVA_HOME/bin/javac" -proc:none -cp "$android:$app:$core:$KOTLIN_STDLIB" -h "$work" -d "$work/classes" \
    "$src/MediaLab.java" "$src/android/CpuClock.java"
args=()
for name in VisionInput VisionRgb ReplayWindow ReplayUnit EncodedReplayKt VisionObject; do
    args+=(-C "$app" "myicsee/app/camera/$name.class")
done
"$JAVA_HOME/bin/jar" cf "$work/bench.jar" -C "$work/classes" . "${args[@]}"
"$ANDROID_HOME/build-tools/35.0.0/d8" --min-api 30 --lib "$android" --output "$work/lab.jar" \
    "$work/bench.jar" "$core" "$KOTLIN_STDLIB"
echo 'Android benchmark DEX built' >&2
[[ $mode != --dex-check ]] || exit 0
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to a recent NDK}"
cc="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android30-clang"
rustc --edition 2021 --crate-name media_kernels --crate-type staticlib --target aarch64-linux-android \
    -C opt-level=3 -C codegen-units=1 -C panic=abort -C relocation-model=pic \
    -o "$work/libkernels.a" "$src/media.rs"
"$cc" -O3 -std=c11 -fPIC -shared -I"$work" "$src/bridge.c" "$work/libkernels.a" \
    -Wl,-z,defs,-z,max-page-size=16384,--gc-sections -ldl -lm -llog -o "$work/libmedia_lab.so"
echo 'ARM64 JNI built' >&2
[[ $mode == --run ]] || exit 0
[[ $("$adb" shell getprop ro.product.cpu.abilist64 | tr -d '\r') == *arm64-v8a* ]]
[[ $("$adb" shell getprop ro.build.version.sdk | tr -d '\r') -ge 30 ]]
remote=$("$adb" shell mktemp -d /data/local/tmp/myicsee.XXXXXXXX | tr -d '\r')
[[ $remote =~ ^/data/local/tmp/myicsee[.][A-Za-z0-9]+$ ]]
"$adb" push "$work/lab.jar" "$work/libmedia_lab.so" "$remote/" >&2
"$adb" shell "chmod 444 '$remote/lab.jar' && chmod 555 '$remote/libmedia_lab.so' && CLASSPATH='$remote/lab.jar' LD_LIBRARY_PATH='$remote' /system/bin/app_process64 -Djava.library.path='$remote' /system/bin MediaLab"
