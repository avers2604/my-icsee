# K11.2 — opt-in Macrobenchmark and Baseline Profile generator
Parent fb751c75fa4894b87e15729bb349b4a1ea135be2. No APK build or device run in this change.

## Configuration
- Opt-in Gradle property -PenableBenchmarks=true creates :macrobenchmark and an app benchmark build type. Normal settings include only :app and :core; normal debug/release dependency graphs and manifest stay unchanged. Target APK has package myicsee.app.benchmark, debug signing, non-debuggable, profileable via benchmark-only manifest, no INTERNET permission, no observation service. Do not populate the isolated package with real camera records. The test target is an empty-vault offline startup, not a production camera workload.
- Pin AndroidX Benchmark Macro JUnit4 1.3.4 (published Kotlin stdlib 1.8.22 and UIAutomator 2.3.0), Test Runner 1.6.2, ext JUnit 1.2.1 and benchmark-only ProfileInstaller 1.4.1. Keep AGP 8.7.3, Kotlin 2.0.21, SDK35/JDK17. Version candidates checked against documentation, but resolved AAR metadata and compile/runtime compatibility are NOT established until Gradle validation. No Baseline Profile Gradle plugin or automatic generated profile copy in this change.
- HomeBenchmark: 10 process-cold launches, StartupTimingMetric and FrameTimingMetric, CompilationMode.None, no error-suppression flags. Frame metrics are UI during launch, not video rendering. HomeProfileGenerator: BaselineProfileRule startup-only with includeInStartupProfile, API33+ for initial non-root test path. Actual baseline profile is not generated or included yet.

## Explicit validation and local device use
Use Gradle 8.9 and JDK17 with Android SDK35. First configure and compile the optional module:
    gradle -PenableBenchmarks=true :macrobenchmark:compileBenchmarkKotlin
Then, only when deliberately building/installing test APKs on a dedicated authorized device:
    gradle -PenableBenchmarks=true :macrobenchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=myicsee.benchmark.HomeBenchmark
    gradle -PenableBenchmarks=true :macrobenchmark:connectedBenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=myicsee.benchmark.HomeProfileGenerator
Verify tasks with :macrobenchmark:tasks --all if AGP variant task naming differs. Do not suppress errors from non-profileable/debuggable/thermal/emulator configuration. Inspect generated manifest (package, profileable, INTERNET removal, observation removal), dependency graph and OSV before device run. Keep outputs locally; benchmark traces can contain device/process information. Compare real devices with matched temperature, brightness, refresh, compilation mode and APK configuration. No camera content or real credentials in benchmark runs.

Baseline output is a candidate, not a shipped optimization: inspect generated text rules, confirm app namespace matches production, strip/avoid any benchmark-only classes, verify no identifiers, review release packaging and ProfileInstaller compatibility before adding to production. Measure NONE versus an actually installed baseline with otherwise identical configuration. No fabricated rules, no automatic copy into app/src/main and no measured speedup yet.

## References
https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview
https://developer.android.com/topic/performance/baselineprofiles/create-baselineprofile
https://developer.android.com/jetpack/androidx/releases/benchmark
https://mvnrepository.com/artifact/androidx.benchmark/benchmark-macro-junit4/1.3.4/dependencies

## Verification status
Configuration and instrumentation scenarios added. Local runtime lacks Gradle/Android SDK/device and cannot fetch Maven or GitHub directly; actual Gradle compilation, merged manifest, profile generation and hardware tests remain pending. Normal CI is unchanged and does not compile optional module. No dependency changes to regular app intended, no APK generated, main and test/first-apk unchanged.
