# My iCSee

Independent local-first Android client for home IP cameras. Not affiliated with iCSee or Xiongmai.

## Goals
- Android 11+; Kotlin; Jetpack Compose / Material 3; Russian and English.
- No ads, subscriptions, required backend, or mandatory cloud login.
- ONVIF discovery/control and RTSP media; DVRIP/XM adapter for camera-native advanced features.
- Prioritize native auto-tracking, human detection, white light, day/night, sound/light alarms. PTZ, presets, patrol, duplex audio, SD archive, image settings, time and diagnostics.
- No camera firmware modifications, credential extraction or default-password guessing. Explicit user-provided device credentials; stop on authentication failure, respect lockouts; redact secrets.
- Camera capability detection: unsupported or unverified operations must not appear as working. Read back settings after explicitly requested writes.
- Hardware acceptance: two user-owned cameras, including X3-WQ-B. ONVIF video/PTZ/audio reported working with ViewTile; DVRIP authentication unverified (Ret:205 observed).
- No personal IP addresses, serial numbers, credentials or device screenshots in this public repository.
- Reusable protocol-independent camera core for possible My TV Cameras integration.
- Evaluate upstream projects and their exact licenses before importing any code: voidnullvalue/Icsee-android, dbuezas/icsee-ptz, ONVIF Camera Kotlin; ViewTile as UX reference only.

## Milestones
1. Testable camera core and safe session policy.
2. Diagnostic Android APK: manual connection and ONVIF discovery; authenticated capability inspection; DVRIP compatibility; light/tracking only after successful authorized capability detection.
3. Video, PTZ, audio and reconnect reliability.
4. Compose UI, native smart features and settings.
5. SD archive, events, profiles, scheduling.
6. Optional remote access through user-controlled VPN; optional on-device AI and Android TV.

## Android 0.2.0 beta 3

Wi-Fi discovery now checks for an available direct local network when Android uses a VPN or mobile data by default. Camera connections use the same local network selection rules. VPN policies can still block direct access. The optional Wi-Fi preview installs alongside earlier builds. The [quick start](docs/ANDROID-0.2.md) covers setup, troubleshooting and the simulated network tests.

The Kotlin development branch includes Material 3 camera cards and appearance settings, manual ONVIF and RTSP setup, and a local event log linked to the SD archive. Compatible cameras handle human detection and motor tracking. The app reads back each confirmed change, groups camera-reported human events locally, and limits duplicate alerts. See the [Russian quick start and build guide](docs/ANDROID-0.2.md).

The optional preview APK has a separate application ID and test signing key. Hardware compatibility, physical acceptance and production signing are pending. On-device inference stays isolated from the shipping player.

See [hardware acceptance plan](docs/HARDWARE-ACCEPTANCE.md) and [pre-release audit](docs/MOBILE-RELEASE-AUDIT-48.md).
