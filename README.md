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

## Android 0.2.0 beta 9

The design preview (`-PenablePreview=true -PdesignPreview=true`, package `myicsee.app.preview.design`) updates beta 8 when signed with its test key. The Wi-Fi preview through beta 7 uses a separate package and storage. Keep that app if you still need its profiles.

All app and core production sources are now Kotlin. Java fixtures still check interop. [HEVC measurements](docs/KOTLIN-K13-DIRECT-STREAM.md) compare direct Kotlin with the Rust JNI experiment on Linux. Rust remains outside the APK while the mixed workload is slower and on-device performance is unknown.

Discovery returns distinct cameras before alternate service URLs within its 16-row limit. Playback has separate deadlines and event listeners for each lens. A failed secondary stream leaves a healthy primary stream running. Switching cameras releases the previous decoders before creating new surfaces.

Open live video from the camera tile. Pan, sound, talk and light are grouped below the video. The pad keeps the video visible. The setup page shows devices before diagnostics, with optional credentials and a separate search report. The event history groups notifications by date and offers a camera filter when more than one device has reported events.

Hold an arrow to pan or tilt and release to request Stop. ONVIF uses the selected lens and loads detailed steps and presets on request. The experimental XM pad uses one explicit login for successive movements on channel 1. Each hold is limited to three seconds. Confirm a clear path and check physical stopping on your camera.

XM discovery listens on both the query source port and UDP 34569 and tries two IPSEARCH framing versions. The UI distinguishes a busy camera connection, a network delay and an explicit login refusal. There are no automatic credential or motion retries. Physical compatibility with X3-WQ-B remains unverified.

See the [setup guide](docs/ANDROID-0.2.md) and [previous beta 6 review](docs/ANDROID-BETA6-AUDIT.md). The discovery variants were compared with [OpenIPC Device Manager](https://github.com/OpenIPC/dms/blob/master/dms.py) and [python-dvrip](https://github.com/alexshpilkin/dvrip). See also [icsee-ptz](https://github.com/dbuezas/icsee-ptz) for DVRIP controls.

The Kotlin development branch includes Material 3 camera cards and appearance settings, manual ONVIF and RTSP setup, and a local event log linked to the SD archive. Compatible cameras handle human detection and motor tracking. The app reads back each confirmed change, groups camera-reported human events locally, and limits duplicate alerts. See the [Russian quick start and build guide](docs/ANDROID-0.2.md).

The optional preview APK has a separate application ID and test signing key. Hardware compatibility, physical acceptance and production signing are pending. On-device inference stays isolated from the shipping player.

See [hardware acceptance plan](docs/HARDWARE-ACCEPTANCE.md) and [pre-release audit](docs/MOBILE-RELEASE-AUDIT-48.md).
