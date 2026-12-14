# K12.4 — Maven license declaration inventory (review only)
Parent 6a756518295593c0decdd9134a9434689c935d4b.

## Verified CI evidence before this change
- Regular Android validation 49402421798 succeeded: 114 external Maven coordinates in debug and release, 0 OSV advisory matches, artifact 16814446465.
- Integrity candidate job 49402959419 succeeded: 114 locked runtime coordinates, 380 metadata components, 681 SHA-256 entries; artifact 16814067255. These are unapproved candidates, not activated lockfiles/checksums. Independent provenance review remains necessary.
- Benchmark run 49402959325 confirmed manifest isolation, 114 target components / 0 matches, 46 instrumentation components / 4 matches across 3 Wire advisories. dependencyInsight identifies benchmark-common and benchmark-macro 1.3.4 as the source of Wire 4.9.7. No test execution until the audit passes. Keep ADB probe available. Evaluate later AndroidX Benchmark releases in an isolated compatibility spike; no force substitution or advisory waiver.

## License review
The new opt-in Gradle init script uses ArtifactResolutionQuery with MavenModule/MavenPomArtifact for the exact external component IDs of resolved app runtime configurations, copying only bounded POM files to the build directory (no archive extraction, no additional repository, no execution of POM contents). Python reports each debug/release coordinate, direct declarations, cautious SPDX candidates for known exact labels/URLs, unknown/conflicting/multiple declarations, missing POM and coordinate mismatch. No inheritance of license metadata guessed, no implicit AND/OR for multiple declarations. Reject oversized/invalid XML and DTD/entity declarations. File names hash coordinates, not POM bytes. Separate path-filtered workflow uploads only the review JSON. Successful report generation is NOT license clearance.

Before release: resolve parent POMs and property expressions for missing declarations, inspect upstream release-specific LICENSE/NOTICE and packaged third-party components, review copyleft/dual-licensing and attribution obligations, retain existing imported source notices (licenses/ICSEE-ANDROID-MIT.txt, licenses/ICSEE-PTZ-MIT.txt, licenses/MY-TV-MIT.txt), and add reviewed license records/NOTICE to distribution and SBOM. Do not equate POM declaration with legal compliance. Benchmark and plugin/tool licenses are outside this first report scope. No dependencies or permissions changed, no APK assembled.

## Local verification
RED missing license_inventory module; GREEN all seven unittest cases passed locally, covering explicit declarations, missing and parent-only metadata, identity mismatch, ambiguous declarations, malformed/oversized XML, report order and invalid coordinates. Exact Git blobs: ab2f1db57bb5ecd8973fc87b47d5afe2f4e1e124 (generator), 4a8da899716df38b5486bb8737d9b5d899ec4b23 (tests). Gradle POM collection and real counts remain pending CI; no local Gradle/SDK. Next: verify license workflow, investigate Wire-compatible benchmark upgrade, add bounded deterministic protocol mutation tests and static-analysis gates. Main and first APK branch unchanged.

Reference: https://docs.gradle.org/8.9/javadoc/org/gradle/api/artifacts/query/ArtifactResolutionQuery.html ; https://developer.android.com/jetpack/androidx/releases/benchmark .
