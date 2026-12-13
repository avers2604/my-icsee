# Android stack upgrade candidate — 2026-12-13
Branch upgrade/android-stack-2026-12, based on main 2fedb5ba14d176846ab8f806ab3b39a0134071f2. Stable releases selected, not alpha or RC. AGP 9.4.1 and Kotlin 2.5.0 are within the published KGP compatibility table; Gradle 9.6.0, JDK 17, compile SDK 37 (required by Compose 1.12+). Built-in Android Kotlin replaces the external kotlin-android plugin; JVM core and Compose compiler plugin remain. Java target 17; minSdk 30, targetSdk 35 unchanged. Media3 1.11.1, Compose BOM 2026.12.00, Activity 1.13.0, coroutines 1.11.0. Existing JUnit and test-only JSON held until separate review. No new runtime libraries, permissions or cloud services. CI runs checkDebugAarMetadata, compile, unit tests and lint on pushes to this upgrade branch; no assemble/package APK command. Do not merge until successful checks; validate actual camera RTSP, same-LAN socket restriction, audio, two lenses, snapshot, archive and lifecycle on devices before release. Documentation compatibility does not prove resolved transitive dependencies or source compilation.
References:
https://kotlinlang.org/docs/gradle-configure-project.html
https://developer.android.com/build/releases/about-agp
https://developer.android.com/build/migrate-to-built-in-kotlin
https://developer.android.com/develop/ui/compose/setup-compose-dependencies-and-compiler
https://developer.android.com/develop/ui/compose/bom
https://developer.android.com/media/media3/exoplayer/rtsp
https://developer.android.com/jetpack/androidx/releases/activity
https://github.com/Kotlin/kotlinx.coroutines/releases
