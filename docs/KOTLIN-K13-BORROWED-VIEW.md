# K13.4 — compare borrowed Kotlin and Rust views before JNI
Parent b26432ecfc1352f41674bd95512ba2f8d35bb24e.

## Verified baseline
Host CI 49633039070 succeeded: exact 3259/3259 parity, 3 Rust tests, first three-mode benchmark. Median of batch averages, ns/op (320 / 1400 / 16384 byte payload): Kotlin copy 161.66 / 388.60 / 1127.28; Rust copy 13.65 / 41.66 / 445.61; Rust borrow 3.18 / 3.09 / 3.36. These are isolated host measurements, not Android or end-to-end video speedups. Android validation 49633038968 succeeded. Coverage job 49633039085 failed resolving existing Kotlin test dependencies due to Maven Central HTTP 429; requested rerun, not a source regression or waived check.

## Experimental fourth mode
Test-source-only RtpPayloadView retains an array plus bounded offset/length rather than copying the payload. Bounds checked indexed reads; no array exposed or production call sites. Kotlin cannot enforce Rust's borrowing/immutability contract; caller must not mutate/reuse the array during view lifetime. Test demonstrates aliasing and rejects negative/out-of-range indices. Do not retain such a view in the production assembler without ownership proof. Existing copy parser remains unchanged. This candidate also uses direct unsigned header assembly rather than fold; comparison is not a pure copy-cost isolation.

Extend the Kotlin reference generator with exact admission/header/every-byte comparison against the borrowed view; output corpus remains byte-for-byte identical. Existing Rust parity continues unchanged. Four-mode timing benchmark uses identical deterministic fixtures and checksums, alternates Kotlin order; Rust modes retain prior sequential order. Validate all 12 rows, reject missing/duplicated modes and wrong checksums, keep batch median/p95 caveat.

## Actual local verification
RED: compile failure missing RtpPayloadView. GREEN: 3259/3259 cases match production copy parser; 2148 accepted; generated corpus cmp identical to baseline. Indexed access/aliasing test passed. Kotlin host benchmark 126 timed batches, all independent checksum values match. Local medians for Kotlin copy vs borrow (ns/op): 320 = 267.35 vs 227.84; 1400 = 225.55 vs 36.82; 16384 = 3461.65 vs 24.65. Separate host run, not comparable numerically to prior CI Rust timings. Python summary tests 3/3 passed. Local toolchain kotlinc 1.9.0/JRE21 differs from CI Kotlin2.0.21/JDK17; local Rust/Gradle unavailable. New four-mode CI not yet verified.

Tested blob hashes: view 7a24b3dc812d33250293da46e1afd7c408bc552c; bounds test c94e2c103eb9e2e4892fd79c62f35db598835c82; parity corpus f807883b6bf3240ac221220d47a9cc76786c9855; benchmark 3be9f261fb52c4fe7578b51d2404aee96ab23331; summary 325d00dc397569a599e4d0e3e4aa342c842ed673; summary tests ddb89d068e4276375f9285673c06c09e69ff94a5.

## JNI gate
Measure same-run four modes first. Next compare actual assembly path and copy ownership, sustained replay, allocations and GC. If worthwhile, isolate a bounded host JNI test with batch metadata and input buffers, no camera or Android runtime changes. Test equivalent output and lifetime/cancellation, then ARM64/Android API30. Do not promote Rust based on microbench alone. GPUI remains separate K15 spike; no UI or runtime dependencies in this commit. No APK, permissions, main/first APK branch changes.
