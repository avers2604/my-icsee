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

## Android 0.2.0 beta 30

[Вход для управления, пауза после отказа и действия при Ret 205](docs/ANDROID-BETA30.md)

## Android 0.2.0 beta 29

[Сопоставление каналов, выбор цели, забытые вещи, виджет и замер задержки](docs/ANDROID-BETA29.md)

## Android 0.2.0 beta 28

[Выбор APK, подключение двух объективов, события на телефоне и отрывки с SD](docs/ANDROID-BETA28.md)

## Android 0.2.0 beta 27

[Компактная сборка, сравнение с β26 и проверка обновления](docs/ANDROID-BETA27.md)

The home preview keeps both ARM ABIs, FunSDK and the on-device detector in one APK. It shrinks unused code and resources, maps the packaged model directly, and reduces allocations in the camera list, detector and replay buffer. Package `myicsee.app.preview.home`, version code 28.

## Android 0.2.0 beta 26

[Один экран просмотра, первое подключение, поворот, архив и ИИ телефона](docs/ANDROID-BETA26.md)

The Android preview uses one viewer and a single camera settings entry. It adds opt-in local access for verified camera actions, drag-to-pan controls, an hourly SD timeline with event markers, a short clip preview, additional camera settings and an optional on-device person-triggered light. Direct FunSDK operation still needs hardware acceptance. No cloud keys are included. Package `myicsee.app.preview.home`, version code 27.

## Android 0.2.0 beta 25

[Прямой вход в управление XM, каналы, события и архив](docs/ANDROID-BETA25.md)

The local SDK preview adds a direct camera menu action, channel changes in one authenticated session, playback speed and seeking, event-to-SD search, camera and stream diagnostics, and verified orientation settings. The single live list remains the home screen. Local FunSDK operation still needs hardware acceptance. No cloud keys are included. Package `myicsee.app.preview.home`, version code 26.

## Android 0.2.0 beta 24

[Один экран камер и локальное управление через FunSDK](docs/ANDROID-BETA24.md)

The home preview shows one live feed list with up to two active cards. The optional `-PenableLanSdk=true` build adds experimental direct Xiongmai controls, media, SD playback, channel settings and local event history. SDK login starts only on request. Hardware acceptance is pending. This APK contains no cloud keys. Package `myicsee.app.preview.home`, version code 25.

## Android 0.2.0 beta 23

[Как проверить управление и журнал на двух камерах](docs/ANDROID-BETA23.md)

The home preview adds camera shortcuts below each live feed, a network selector with Android route status, adjustable timed PTZ, clearer control login options and per-day event counts. Direct camera access requires no gateway. Package `myicsee.app.preview.home`, version code 24. Sign with the same identity as beta 22 to update in place. The regular APK excludes FunSDK.

## Android 0.2.0 beta 22 (previous preview)

[Что изменилось и как проверить на двух камерах](docs/ANDROID-BETA22.md)

The Android 11+ preview uses direct camera connections and optionally an existing VPN. Home and Together remember lens selection and can switch between explicitly approved routes. This update adds timed PTZ, light setting confirmation, SD archive time search and optional text-only person alerts during viewing. The standard APK excludes FunSDK. The [optional XM build](docs/XM-REMOTE-11.md) pins version 5.1.6 and requires developer credentials. Package `myicsee.app.preview.home`, version code 23. Use the same signer as beta 21.

## Android 0.2.0 beta 21 (previous preview)

[Обновление интерфейса и проверка на телефоне](docs/ANDROID-BETA21.md)

The Android home preview keeps package `myicsee.app.preview.home` and advances to version code 22. Use the same signing identity as the installed beta 20 for an in-place update. The new camera list exposes lens switching, archive access and pinning. The player separates frequent actions from advanced settings. Events can be filtered by review state and source.

## Android 0.2.0 beta 20 (previous preview)

[Что изменилось и как проверить на двух камерах](docs/ANDROID-BETA20.md)

The beta 20 home preview was distributed as `myicsee.app.preview.home` with version code 21. A local rebuild needs the same signing identity as the installed copy to update it in place. Signing keys are excluded from this source distribution. Build with JDK 17, Gradle 8.9 and Android SDK 35.

```sh
gradle -PenablePreview=true -PhomePreview=true :app:assemblePreview
gradle -PenablePreview=true -PhomePreview=true -I tools/wifi-tests/init.gradle :core:test :core:verifyCore :app:testPreviewUnitTest
```

## Android 0.2.0 beta 19 (previous preview)

Build the local test APK with `gradle -PenablePreview=true -PhomePreview=true :app:assemblePreview`. This preview uses the new package `myicsee.app.preview.home` and a different test certificate. Keep beta 18 installed and add cameras once to beta 19. No credentials or keys are bundled.

Home now starts up to two visible saved cameras automatically with audio disabled. It uses distinct local addresses, an independent route and first-frame deadline for each stream, and one shared decoder lease. A live badge appears only after rendering. Selecting a card releases both home players before opening controls. Returning to Home waits briefly for decoder handoff and restarts eligible cameras. Leaving Home pauses both players. Access refusals are retained by host in the view model until the user retries. Pause at the top to switch to stills and timed previews.

In portrait mode the viewer uses the aspect ratio reported by the decoder and the selected region. Stacked 2304×2592 video fills the available width on a tall phone and each selected half returns to 16:9. Controls remain scrollable below the image. Phone vision has a persistent stop control in the header.

[Video recovery](docs/ANDROID-0.2.md#если-вместо-видео-чёрный-экран) keeps a sanitized failure reason after teardown. A deliberate retry can refresh the original ONVIF URL, select a profile from the same source, or edit the path of a manual RTSP camera. Playback reacquires the approved network and decoder lease. Manual changes require a rendered frame and a separate save action. Bounded automatic recovery can reconnect, try one same-source profile or increase buffering. An automatic replacement can be remembered after eight seconds of stable video. Turn this off in viewer settings to keep the previous stream. Authentication failures stop the sequence. Compatibility mode extends initial buffering for the current session. Media3 1.8.0 is covered by HEVC aggregation and RTSP userinfo regression tests.

A two-camera view selects one lens per device and keeps errors independent. Live card previews show their remaining time and can be extended once without reconnecting. The full-screen PTZ control can be dragged. Compatible cameras support setting the ONVIF speed and creating a new preset. Continuous Home playback has no one-minute cutoff. Pinch or double-tap to zoom. Gallery capture stores a JPEG or up to 60 seconds of silent MP4. Disabling it also disables swipe motion. Live playback prefers compatible hardware HEVC decoders with software fallback. The diagnostics screen reports the actual decoder and time to first frame.

Each supported XM workflow reuses its own authenticated connection during a short foreground interaction. Light switching, native tracking and SD archive search recheck the selected state. PTZ stays isolated so other operations cannot queue ahead of Stop.

For viewing outside the home, pin each saved camera to an explicitly approved [home VPN route](docs/ANDROID-0.2.md#просмотр-вне-дома). This needs a VPN already configured on the phone and home network. To allow automatic switching, approve Wi-Fi and the VPN together at home. Selection is restricted to that pair of connections for this process. Losing an approved route never authorizes a new network. Wi-Fi discovery is unchanged. The local APK can store an encrypted XM serial from a selected QR image or manual entry. It does not contain FunSDK. [Optional Xiongmai integration](docs/XM-REMOTE-11.md) requires separate approval and a dedicated build. The standard preview contains no vendor credentials.

All app and core production sources are now Kotlin. Java fixtures still check interop. [HEVC measurements](docs/KOTLIN-K13-DIRECT-STREAM.md) compare direct Kotlin with the Rust JNI experiment on Linux. Rust remains outside the APK while the mixed workload is slower and on-device performance is unknown.

Discovery returns distinct cameras before alternate service URLs within its 16-row limit. Playback has separate deadlines and event listeners for each lens. A failed secondary stream leaves a healthy primary stream running. Switching cameras releases the previous decoders before creating new surfaces.

Open live video from the camera tile. Pan, sound, talk and light are grouped below the video. The pad keeps the video visible. The setup page shows devices before diagnostics, with optional credentials and a separate search report. The event history groups notifications by date and offers a camera filter when more than one device has reported events.

With PTZ open, hold an arrow or drag over the video. Release to request Stop. ONVIF uses the selected lens and loads detailed steps and presets on request. The experimental XM pad uses one explicit login for successive movements on the selected motor. Query PTZ and channel capabilities before moving. Multi-view devices require a confirmed channel. Legacy single-view cameras retain channel 0. Each gesture is limited to three seconds. Confirm a clear path and check physical stopping on your camera.

XM discovery listens on both the query source port and UDP 34569 and tries two IPSEARCH framing versions. The UI distinguishes a busy camera connection, a network delay and an explicit login refusal. There are no automatic credential or motion retries. Physical compatibility with X3-WQ-B remains unverified.

See the [setup guide](docs/ANDROID-0.2.md) and [previous beta 6 review](docs/ANDROID-BETA6-AUDIT.md). The discovery variants were compared with [OpenIPC Device Manager](https://github.com/OpenIPC/dms/blob/master/dms.py) and [python-dvrip](https://github.com/alexshpilkin/dvrip). See also [icsee-ptz](https://github.com/dbuezas/icsee-ptz) for DVRIP controls.

The Kotlin development branch includes Material 3 camera cards and appearance settings, manual ONVIF and RTSP setup, and a local event log linked to the SD archive. Compatible cameras handle human detection and motor tracking. The app reads back each confirmed change, groups camera-reported human events locally, and limits duplicate alerts. See the [Russian quick start and build guide](docs/ANDROID-0.2.md).

The optional preview APK has a separate application ID and test signing key. Hardware compatibility, physical acceptance and production signing are pending. Local person detection uses EfficientDet Lite0 and LiteRT on demand during live viewing. Snapshot notifications and limited horizontal ONVIF follow are separate choices. See licenses/vision-model.txt and app/src/main/assets/vision/NOTICE.txt. Test motion with a clear path and verify stop on the physical camera.

See [hardware acceptance plan](docs/HARDWARE-ACCEPTANCE.md) and [pre-release audit](docs/MOBILE-RELEASE-AUDIT-48.md).
