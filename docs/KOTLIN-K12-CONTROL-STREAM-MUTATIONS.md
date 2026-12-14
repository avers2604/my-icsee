# K12.7 — offline RTSP/SDP/HEVC and control-policy mutation regression suites
Parent 98bda3daba91090f8f67745c1bb83ce5e9ab59e5. JaCoCo coverage workflow 49404819396 completed successfully; actual coverage percentage is not reported here. Regular Android CI 49404819133 was in progress at start.

## Block A: RTSP framing, SDP, HEVC configuration
RtspMutationTestKt, seed 1208: 3000 cases per parser, 9000 total. Synthetic responses and interleaved records; truncated/replaced/appended/random bytes. Simulated short reads (max three bytes per bulk read) and valid response/packet sequence baseline. Accepted frame invariants (status/CSeq/body/header bounds), input unchanged, SDP tracks restricted to original host/port/scheme and normalized path, HEVC metadata dimensions/profile/depth bounds using existing parameter-set fixture. No sockets or native codec calls.

## Block B: DVRIP JSON and ONVIF transport preflight
ControlMutationTestKt, seed 1207: 3000 JSON and 3000 endpoint mutations, 6000 total. Unicode/string/object mutations and response-policy checks; duplicate escaped keys, invalid surrogate, excess length/depth/containers, changed bound-network identity, host/port/scheme/path/query restrictions. Tests only DvripJsonGuard and OnvifTransportPolicy, not complete DVRIP wire parser, SOAP/XML parser, discovery, network authentication or actual Android transport. No credentials or real camera data.

## Verification
Both suites compiled and executed locally with kotlinc and java using exact parent sources:
- RtspTransport a707959c80ef0210cc45d0d8e46a018780a123b8; HevcConfig 56b184bbd7d86112a28f418605715e29c46b6771.
- DvripJsonGuard 0626d8212a84b267a2b0ec103cb8983e03796a17; OnvifTransportPolicy 523de121fea9dcc0ebf371669cdb806913e8f8c4.
- New test blobs RtspMutationTest 015f9c6c6408a12669043d3593741d1889d8bb48; ControlMutationTest 48007297aedd265805f0115be661494fccb799db.
15,000 new deterministic mutations passed, plus explicit boundary checks; cumulative 24,000 input cases across three suites including prior RTP/RTCP/assembler tests. These are counts of generated inputs, not unique vulnerabilities or proof of security. No production behavior changed and no red regression claim. Registered in standalone test script and automatic Gradle verifyCore/coverage discovery. Full CI of new commit pending. No new dependencies, permissions, APK or main/first APK branch changes.

## Remaining
Static-analysis tools (Detekt/ktlint), complete DVRIP framing and ONVIF XML parser coverage, sustained/stateful protocol fuzzing, verified dependency integrity and licensing, benchmark Wire remediation, hardware validation, then Rust feasibility. No production HEVC selection before actual camera tests.
