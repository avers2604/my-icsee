# My TV camera code import

Source: https://github.com/avers2604/my-tv/tree/35a2fc999a4c845d768cf35e4089cb7382f8504d/launcher/app/src
Branch: design/pure-ambient. Source MIT notice retained in licenses/MY-TV-MIT.txt.
Imported Java code (package renamed to myicsee.app.camera; vault namespace changed) and corresponding upstream tests. No TV launcher activities, media assets, firmware, camera-specific user settings or secrets imported.

Imported: ConnectLan, CameraProfile, CameraStreamPolicy, CameraReachability, CameraVault, CameraSocketFactory, OnvifDiscoveryCodec, OnvifDiscovery, OnvifHttpResponse, OnvifMediaCodec, OnvifMediaClient, DvripLightingWire, DvripWhiteLight, DvripLightingStatus, DvripLightingClient, CameraGridPolicy, CameraVideoFrame.
Tests: CameraProfileTest, CameraStreamPolicyTest, OnvifDiscoveryCodecTest, OnvifMediaCodecTest, CameraPtzTest, DvripLightingWireTest, DvripWhiteLightTest, CameraGridPolicyTest.

Staged Android library layer, not a feature-complete UI. None of the imported network clients is called by the existing Kotlin discovery screen yet. Do not expose DVRIP writes until the existing LoginGate is shared per device, Ret:205 mapped to LOCKED, cancellation wired, user confirmation and readback enforced. The source supports classic DVRIP-Web authentication and a narrow experimental single-channel WhiteLight.WorkMode Open/Close transition, not guaranteed compatibility with newer encrypted firmware. Day/night fields are read-only. Auto tracking not implemented in the source. ONVIF supports Media1 and finite relative PTZ, existing presets and Stop. Does not provide a mobile streaming player, duplex audio or archive by itself. CameraGridPolicy only pages a single selected live stream in the original app. No APK assembled; destination Gradle compile and tests pending. No new runtime third-party dependencies.

Next: connect hardened WS-Discovery to the Compose UI and move reusable classes behind a Kotlin facade; wire explicit credential entry, vault, ONVIF profile selection, transport and shared authentication guard; evaluate video engine and hardware; then light and tracking on owner devices. Do not duplicate source protocol implementations.
