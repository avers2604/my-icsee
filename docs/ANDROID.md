# Android development

Initial Gradle configuration: AGP 8.7.3, Kotlin 2.0.21, Gradle 8.9, JDK 17, SDK 35. Versions are intentionally pinned; update after dependency review. Gradle wrapper not yet checked in. No APK assembled in this increment, per project decision.

Initial UI: Russian/English, system light/dark theme, explicit Wi-Fi-only WS-Discovery scan and unverified endpoint list. No login, video or advanced settings yet. Datagram responses are size-limited, parsed without DTD or external entities, and advertised hosts must match the sender IPv4 address. Results are not trusted as authenticated. IPv6 and devices advertising a different host are deliberately not supported yet. Discovery uses a bounded 3-second scan and never follows a URL or sends credentials. Real-device discovery and Android build compatibility remain unverified.

Run pure JVM checks with bash scripts/test-core.sh. Android compilation and installation deferred until the initial functional app is ready. Next: manual endpoint entry, authenticated ONVIF service inspection, credential storage, DVRIP authorized session.
