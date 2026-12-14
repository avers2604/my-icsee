# K12.11–K12.12 — ONVIF numeric peer and SOAP regressions
Parent 94623f2151e0dd21280c1999b0d8afbdb02c1784.

## Verified baseline
Android CI 49407045960 and core coverage 49407046012 succeeded, including the previous DVRIP wire mutation test. Previous static analysis 49407045926 failed resolving both tools after adding explicit attributes. Detekt had previously executed with usage-only configuration. Restore that configuration for Detekt; use ordinary isolated Gradle Java runtimeClasspath for ktlint, with Java 17 and failOnDynamicVersions/failOnChangingVersions unchanged. Report nested resolution causes, retain OSV gate and fail on findings. These configuration changes are not a verified resolution fix until CI. No analyzer version bump or autoformat.

## Numeric ONVIF peer
Add ConnectLan.parsePrivateV4: canonical four decimal octets, no leading zero, strict RFC1918, InetAddress.getByAddress only. Media and PTZ capability decoders use it rather than getByName; OnvifMediaClient stores the validated final peer and uses it for both service endpoint checks and direct bound-network socket connects. Invalid host fails before network selection. TLS host verification and same-network checks retained. No DNS in these changed call sites; not a claim that the entire app no longer uses DNS. No change to RTSP URL query support, vendor discovery or other protocols. Numeric private host requirement already established in CameraProfile, but actual hardware compatibility still required.

Local RED: compile failure missing parsePrivateV4. GREEN: exact parent ConnectLan.java compiled with new test using javac and standalone main (local JUnit annotation stub only); 4 accepted and 16 rejected values passed. Parent blob d1f05ba86b9558b40a9ad54647ed758586bf5460, new implementation c8789371de0d520415f41d96df92cea24a50d831 and test b1de2a1bc6720a40bbef9ed5fab4424c17454e68. Full Android integration not yet compiled locally.

## SOAP tests
New Android local JUnit test covers media/PTZ capability binding to canonical peer, profile decoding and bounds, 1000 deterministic profile mutations plus 1000 capability mutations, oversized/DTD/wrong operation/duplicate body/deep XML rejection. No network, actual camera or credentials. These 2000 additional inputs are scheduled by normal CI, not locally executed. Previous 28,000 cases now confirmed across local and Android CI. No security completeness claim. No new runtime libraries, permissions or APK, no main/test branch changes.

## Remaining
Confirm Android CI and scanner jobs, review and prioritize actual Detekt findings rather than suppress them. Benchmark Wire advisories, independent artifact verification and eight license review items remain open. Next security audit and K13 native feasibility.
