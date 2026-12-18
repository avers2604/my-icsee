# K12.3 — reviewable dependency integrity candidates
Parent 90b88847866d6031dd12fce7e576d06112a2ab5a.

## Candidate generation
Separate read-only GitHub workflow, Gradle 8.9, cache disabled for this candidate job. Init script activates locking only for app debug/release runtime configurations; it is NOT used in ordinary builds. Generate lock state from resolved inventories, run existing OSV gate, collect Gradle-generated SHA-256 metadata using help (no APK task), compare lock entries with both inventories, verify candidate XML shape (metadata enabled, no trust exceptions, one 64-hex SHA-256 per listed artifact). Publish candidate files with .candidate suffix and commit provenance, 30 days. No automatic commit, promotion or enforcement. The checksum collector may resolve additional build/test/plugin configurations; scope is wider than runtime lock scope and not yet complete. Generation can fail on unresolved artifacts, incompatible configurations or network rate limiting; preserve the failure.

Next approval step: review upstream artifact origins from Google Maven / Maven Central / plugin portal and authoritative signatures/checksums when available, inspect all metadata and lock diffs, independently corroborate downloaded bytes, then commit approved verification-metadata.xml and lockfile, activate strict runtime locks and Gradle strict verification in ordinary CI. Verify clean cache, missing checksum failure, modified artifact rejection, debug/release unit and lint. Extend scope only after benchmark fix. SHA-256 pins bytes, not publisher identity. Never auto-trust a newly downloaded file or skip verification on an error.

## Benchmark security blocker
Run 49402421653: merged manifest isolation PASSED; benchmark target 114 resolved Maven coordinates, 0 OSV advisory matches; instrumentation package 46 coordinates, 4 matches across 3 advisory IDs (Wire 4.9.7):
- GHSA-7xpr-hc2w-34m9 (wire-runtime and wire-runtime-jvm)
- GHSA-9rm7-3qhh-h2mc
- GHSA-pwf9-q62p-v7wc
This is the optional instrumentation graph, not the normal app. Patched stable wire-runtime version for these three advisories is at least 6.4.5; older wire-runtime-jvm coordinate requires review/replacement per upstream advisory. Do NOT force major-version substitution without resolving exact dependency path, Kotlin metadata compatibility and binary compatibility with generated benchmark/Perfetto adapters. Added dependencyInsight step before OSV. Keep OSV fail-closed and no instrumentation device runs until resolved. ADB performance probe remains available. No blanket exclusions or suppressions.
Sources: https://osv.dev/vulnerability/GHSA-7xpr-hc2w-34m9 ; https://osv.dev/vulnerability/GHSA-9rm7-3qhh-h2mc ; https://osv.dev/vulnerability/GHSA-pwf9-q62p-v7wc ; https://docs.gradle.org/8.9/userguide/dependency_verification.html ; https://docs.gradle.org/8.9/userguide/dependency_locking.html .

## Verification
Local RED: missing module. GREEN: all six Python unittest cases passed; actual local Git blobs implementation 2396baf59d2cd00c9163e19c95338d0b89586a07 and tests b0827b2c4b331e2345b66e3979ad7f3caf5f4094. Checks include exact per-variant lock coverage, version drift, unknown configurations, invalid or multiple checksums, trust bypass and DTD rejection. No Gradle/SDK locally, no real generated candidate yet; actual workflow and artifact availability pending. Normal build versions, permissions, main and test/first-apk unchanged. No APK assembled.

## Benchmark dependency follow-up for 0.2.0 beta 1

AndroidX `benchmark-common` and `benchmark-macro` 1.3.4 both request Wire 4.9.7.
A constraint in the optional instrumentation module now resolves `wire-runtime` and
`wire-runtime-jvm` to 6.4.5. The app has no Wire dependency. The audit still checks both
graphs independently without exclusions.

With JDK 17 and Gradle 8.9, the benchmark target and instrumentation Kotlin sources
compiled, manifest isolation passed, and the 46-coordinate instrumentation inventory
returned zero OSV matches. A local JVM linkage probe resolved all 48 distinct Wire members
referenced by the AndroidX benchmark bytecode. The generated Perfetto adapter also
encoded and decoded a synthetic trace with two packets. An on-device benchmark remains
unverified.

Recheck the selection and audit after any benchmark dependency change.

```sh
gradle -PenableBenchmarks=true :macrobenchmark:dependencyInsight --configuration benchmarkRuntimeClasspath --dependency com.squareup.wire
gradle -PenableBenchmarks=true :app:compileBenchmarkKotlin :macrobenchmark:compileBenchmarkKotlin :macrobenchmark:writeBenchmarkInventory
python3 scripts/audit_runtime_deps.py macrobenchmark/build/reports/dependencies/benchmark-test-maven.txt
```
