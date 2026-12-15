# K14.5.5 / K14.6 — talk shutdown and release-readiness checkpoint
Parent 4856e6b2d425990819c87d84c956fd36c9e65497. Evidence checked at this commit's preparation; not a release approval.

## Worker ownership
Replace unjoined talk drain thread with a Kotlin TalkDrain scope. Read side uses the same session socket; on EOF/read failure it calls existing session close, never starts a new session. Normal cleanup closes microphone first, then closes the socket and joins the drain thread from the talk worker (not the UI or drain thread), with a 3-second join budget. Interruption is restored after the bounded wait. A timeout is reported as failure, not proof of termination. No extra stream, new network access, audio persistence or automatic retries. Existing microphone admission is held until worker cleanup returns; vendor AudioRecord or Socket.close latency is not bounded by the join budget. Refuse a DVRIP session if its deadline runnable cannot be posted, still close the owned socket in finally.

Local RED: compile of new TalkDrainTest.kt without TalkDrain fails unresolved reference. GREEN: actual kotlinc/java passed cancellation of blocked fake socket, timeout then EOF, repeated close and close-before-start. Tested source blob 98ac08cf972ad4092fee8344f8fa40235677da96; test blob 6644bef60e6b4fa60d87d4c2010d346c22c84b01. Fake socket only, no camera or Android validation. Added main test to scripts/test-core.sh and existing verifyCore discovery. Android integration pending new CI. Hardware T27 must verify microphone indicator, repeated cancel/start, worker count and shutdown.

## Supply-chain review
Add build/configuration files to dependency-candidates workflow push paths so changes to dependency declarations regenerate untrusted candidate reports; no activation of lockfile or verification metadata. Current evidence:
- Android run 49650822411 (0f5d056) succeeded including 114 resolved runtime Maven coordinates, zero OSV advisory matches, variant SBOM generation, app unit tests and Android lint. This is a point-in-time known-advisory check, not a security certification.
- Parent Android run 49651549325 failed before compilation at AAR metadata: Maven Central HTTP 429 for Okio, Kotlin serialization JSON and parcelize runtime POMs. Parent JVM coverage 49651549313 succeeded. New full Android run required; do not ignore failed gate or swap repositories.
- Isolated Detekt run 49651549386 reports 1220 weighted findings; ktlint failed; analyzer dependency inventory checks are separate. No suppressions.
- License declaration run 49403981102 succeeded (older commit). Reports are review-only; upstream notices, unknown/multiple/inherited license declarations still require review.
- Integrity candidate run 49402959419 succeeded (older commit); generated SHA-256 metadata is untrusted until independent provenance review. Do not copy candidates into active build automatically.
- Optional benchmark run 49402959325 failed the dependency advisory gate for Wire transitives. Leave optional benchmark blocked; no override or forced update. ADB performance probe remains available for physical testing.

## Release gate
Not ready for release. Need current Android CI success, static analysis triage, dependency provenance/license review, signed APK identity and SHA-256 when requested, and physical T01–T29 results. No hardware evidence yet. Keep optimized Kotlin/Media3/Compose runtime, Rust host experiments and GPUI feasibility separate. No APK assembled, no runtime dependency version changes, no permission changes, no main/first APK branch changes.
