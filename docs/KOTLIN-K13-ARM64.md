# K13.6 — Android ARM64 cross-build gate
Parent edad60540f6a453c3e6d5558ca298e39270d61c1. Host JNI correctness run 49635567566 passed all 3259 reference inputs, 2148 accepted, 227 JNI calls. Parent host timing 49636617490 was still running when this block started. No decision to use Rust in the production RTP path.

## Isolated build
Separate read-only GitHub workflow, pinned NDK r27c (27.2.12479018) and Rust 1.100.1 (previously observed host CI version). Target aarch64-linux-android with NDK clang target API 30, matching existing minimum Android 11. Build existing batch.rs and bridge.c as a temporary static archive and libprobe.so. No changes to Android Gradle/manifest or packaging. Use RELRO/NOW, non-executable stack, undefined symbol rejection, explicit 16 KiB linker alignment and anonymous version script exposing only Java_myicsee_probe_BatchProbe_parseBatch. No new crates. Toolchain version pins do not establish independently verified provenance; verify artifacts/licenses before promotion. Older NDK selection is an explicit compatibility candidate, not an assertion that it is the latest or a guarantee of Rust/NDK compatibility.

## Structural gate
Bounded stdlib ELF64 reader checks little-endian AArch64 ET_DYN, program-header and segment bounds, load alignment, no W+X, NX stack/RELRO markers, one dynamic table, no interpreter, RPATH/RUNPATH/text relocations, bounded string table, expected SONAME and allowlisted system DT_NEEDED libraries. llvm-nm must report exactly the JNI entry as a defined external text symbol. Records SHA-256, size, actual dependencies and ELF notes in review artifacts; binary itself is not published. This is a structural check of build output, not a general ELF validator, not proof of API-level availability, full RELRO or native memory safety. 16 KiB ELF load alignment alone does not establish APK ZIP alignment or runtime 16 KiB compatibility.

## Local verification
RED missing android_elf module; GREEN seven unittest cases (synthetic ELF headers/dynamic table, wrong ABI/page, W+X/NX, exports, dependencies, dynamic tags, truncation). Also compiled a freestanding synthetic ARM64 ELF with local Clang 17/lld, no NDK or Rust: four PT_LOAD alignments 16384, one export, no DT_NEEDED, structural check passed. It is not the real JNI library. Exact tested script blobs 4f172c36dbae781ed77838954db7b035afd3429c and 3a6b1925a29ccd498c86c0ef1398aca7c90b27aa. Real NDK/Rust cross-build pending CI; no Android runtime execution locally.

## Promotion
Review JNI timing, actual ARM64 linker/ELF results and system dependencies. Test API30 on physical ARM64, separate 16 KiB device, no persistent pointers, malformed input, lifecycle, concurrent calls, memory/power and sustained HEVC assembly. Preserve Kotlin fallback. No APK, permissions, production dependency, main or first APK branch changes. GPUI remains independent K15 investigation.

References: https://developer.android.com/guide/practices/page-sizes ; https://developer.android.com/ndk/guides/other_build_systems ; https://doc.rust-lang.org/rustc/platform-support/android.html .
