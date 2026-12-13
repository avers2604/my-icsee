# Implementation plan

## Current increment
Pure Kotlin login gate and capability model. Tests compile and run with JDK and kotlinc via bash scripts/test-core.sh. No Android APK or network adapter yet. Cooldowns of 300 seconds (lockout) and 10 seconds (network error) are conservative application defaults, not camera firmware guarantees. The gate grants permission to attempt, never schedules automatic retries. Future Android integration must keep one shared gate per device, persist lockout state across restarts where practical and require explicit retry after a lockout.

## Next increments
1. Android application module and diagnostic UI; Android 11 minimum; establish reproducible build.
2. Authorized ONVIF discovery and capability inspection. Use secure XML parser, bounded requests and no credential logging.
3. DVRIP adapter: inspect licensed upstream implementations; authenticate with user-supplied device credentials only; use read-only capability queries initially. Map Ret:205 to LOCKED. Never guess credentials or extract stored passwords.
4. Verify camera-native tracking, light and siren through explicit manual tests; snapshot original setting and read back changes; expose only confirmed functions.
5. RTSP media benchmark (H.264/H.265, hardware decoder, TCP fallback); PTZ, duplex audio and diagnostics.
6. SD archive, events, profiles, scheduling, UI polish. Optional VPN remote access, no exposed camera ports.
7. Consider shared module with My TV Cameras after protocol API stabilizes.

## Acceptance
No hardware compatibility claims before on-device tests. No cloud dependency in local mode. No secrets in diagnostics. Upstream license review before code reuse. No camera-specific identifiers in public test fixtures.
