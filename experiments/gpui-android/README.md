# My iCSee GPUI Android lab — source candidate, not an installable build

Android only. Isolated Gradle root and Rust library, not linked to the main app. API 30 minimum, arm64-v8a initial target, separate package myicsee.gpuilab. Two synthetic camera names and an interactive selection; preview is a placeholder, not a decoded stream. No network permissions, camera permissions, microphone, credentials, deep links, services or providers. The launcher activity must be exported for Android launcher use. Host sets FLAG_SECURE before NativeActivity startup; actual screenshot blocking and merged manifest remain unverified.

Use the mobile guide's pinned GPUI Kit commit 7d9efcd (version 0.6.1), gpui-pre 0.3.4 and mobile commit 0b882efd. This is intentionally NOT the official Kit 1.0 backend: package identities differ. Default features disabled on all direct GPUI dependencies; only Kit component explicitly enabled. Transitive features still need inspection. No copied upstream demo HTTP, TLS bypass, permissions or deep links. Minimal NativeActivity may require additional mobile JNI helpers; investigate based on runtime evidence rather than importing the whole demo.

The isolated GitHub workflow validates source manifest, runs pure Rust state tests, resolves a candidate Android dependency graph and publishes review metadata and a candidate lockfile. It does not compile third-party dependencies, build an APK or run GPUI. Do not build until lockfile, selected features, provenance, licenses and vulnerabilities have been reviewed. Do not install an empty host APK.

Local verification: Python policy RED missing module, GREEN 3 tests passed, actual source manifest passed. Exact tested blobs policy d978bc9f05d1f6284137869bad0f54109b256016, test 1fbc574b710a2321cfd69f407b13fb0c80508c22, manifest 647c9a25f54d240fe98c35dd1bc351e03ffbc606. No rustc, Cargo or Android SDK available locally; Rust state tests, graph resolution, GPUI compilation and runtime are not locally verified.

Previous main Android validation run 49652391904 completed successfully. Coverage run 49652391938 failed resolving Kotlin test dependencies with Maven Central HTTP 429 before tests. Existing static analysis remains open. Production dependencies and root Gradle settings unchanged.

References:
- https://gpui-kit.com/docs/mobile/
- https://github.com/longbridge/gpui-mobile/tree/0b882efdac7f524e0bb0b1d4c886b2aa752f9f20
- https://github.com/longbridge/gpui-kit/tree/7d9efcd2069f9eaa6eb3ba6345aac4aa7d87c9f7
