# Kotlin-first K01 — dependency baseline
Base main 3debd46885424a4525a5a5eb020c001d2766bbb4. Branch migration/kotlin-first. This change does not modify camera protocol, UI, production Kotlin or Java classes, target/min SDK, Media3, Guava constraint or signing. First hardware-test APK branch and artifact remain unchanged.
- Declare Lifecycle runtime-compose, viewmodel-compose, viewmodel-ktx 2.8.3 explicitly, matching the previously resolved Lifecycle family.
- Keep Kotlin 2.0.21 and coroutines 1.9.0. Add coroutines-test 1.9.0 and kotlin-test-junit 2.0.21 as testImplementation in app and core, not runtime.
- Add three JUnit infrastructure smoke tests: cancellation cleanup, virtual time, StateFlow. Keep them in a nested package so the existing 36 top-level standalone programs and scripts/test-core.sh are unaffected.
- CI on this branch: existing Android checks, standalone core suite, focused Kotlin JUnit tests and Android test graph. Audit union of debug and release runtime graphs with OSV and reject test-only modules in app runtime.
- Versions are selected from the agreed migration plan. Local Gradle/Android SDK are unavailable; new dependency resolution, compilation, tests and OSV must be confirmed by actual CI. No claim that these tests verify closing camera sockets. No APK assembled. Do not merge before CI success and review of physical test feedback.
- Next K02: separate Home state/repository via ViewModel and StateFlow, stale callback and lifecycle/cancellation tests. K03+ after this baseline is verified.
