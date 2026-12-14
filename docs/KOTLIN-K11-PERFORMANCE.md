# K11 — repeatable performance baseline
Parent ed5376b7f08c99dd002de083ce9c1d1a61c85fcb. DataStore CI 49397824284 succeeded. Frame-retention CI 49398795456 was in progress at start.

## Local measurement tool
Python standard library only, no Android dependency or permission, no upload. Use a test device with authorized USB debugging, installed app, screen on, observation/recording/export stopped. Do not use startup mode during active monitoring. No APK assembled in this block.

From repository root:
- python scripts/perf_probe.py snapshot > local-snapshot.json
- python scripts/perf_probe.py startup --runs 10 --allow-force-stop > local-startup.json

Optional --serial selects the authorized ADB device; it is not printed. Snapshot reads pidof, dumpsys meminfo for exact PID, cpuinfo and gfxinfo for the app. No state-changing command in snapshot. Recheck PID; missing/ambiguous metrics are null, not zero. CPU is Android's recent aggregate CPU sample (can exceed 100% on multicore), not a precise interval average. PSS is one sample in KiB. Gfxinfo reflects UI rendering history; p50/p95 are Android's summary, not video frame timing or a controlled test window. Startup explicitly force-stops the entire app (including observation), starts only MainActivity, collects am start -W TotalTime; rejects explicit non-cold LaunchState, accepts older Android output without the field. Process-cold, not a reboot or disk-cache-cold test, not TTFF or full content readiness. No data clear, no raw dumps/screenshots/logcat, no addresses or credentials in output. JSON contains allowlisted measurements only. Keep reports locally and outside public repository.

## Device comparison protocol
Use same device/OS, same signed build type, camera/stream quality, LAN, display refresh rate and brightness, power mode, battery/thermal conditions. Allow temperature to settle. Record app commit and conditions separately without identifiers. Do not compare debug and release as if equal.
1. Ten cold launches on test device; median and nearest-rank p95 (with 10 samples p95 is maximum; use 20 for better resolution).
2. Home idle after load, single silent still, live card preview, dual-lens fullscreen, archive playback: snapshot at start and after 30s where mode permits. Manual controls only.
3. HEVC short and extended diagnostics: first-frame metric from UI, success/error, cancellation, no automatic retry; measure PSS before/after. Do not treat UI frame stats as decoder drops.
4. Ten open/close cycles, background/foreground, rotation, PiP and archive/live handoff; check process identity, stable post-idle PSS trend and correct release. PSS alone does not prove a leak. Use heap analysis locally if growth persists, never upload heap dumps containing credentials.
5. Energy: controlled unplugged A/B test over equal duration, fixed brightness/refresh, same stream and thermal conditions; record charge/energy via supported device tools. CPU or battery percentage alone is not reliable energy consumption. No actual energy measurement implemented.

## Macrobenchmark / Baseline Profiles preparation (not integrated)
Next stage: use dedicated benchmark module targeting release-like, locally signed, non-debuggable profileable build, with no runtime benchmarking libraries in production. Pin a compatible AndroidX Benchmark and Baseline Profile plugin only after checking AGP 8.7.3 / Kotlin 2.0.21 / SDK35 metadata. Use StartupTimingMetric and FrameTimingMetric, StartupMode.COLD, compilation modes separated, deterministic no-camera home startup and test-only fixtures; no real camera credentials, screenshots or network calls in automated profile generation. Physical device for performance, supported emulator/device for profile generation; verify generated profile and R8 packaging before merge. Never weaken FLAG_SECURE or export the diagnostic Activity for benchmarks. Actual profile generation, LeakCanary integration, Perfetto traces and measurements are not completed. No fabricated baseline or percentage speedup.

Sources: https://developer.android.com/tools/dumpsys ; https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview ; https://developer.android.com/topic/performance/baselineprofiles/overview .

## Verification
Local RED: missing perf_probe module; GREEN: six Python unittest cases passed; startup without opt-in rejected with exit 2. Local blob hashes: probe 5b33a38611095d1d1843a84ccea829bc9f68cd07, tests 4977b05b85a575bd7c68d33a00ab76230af820a9. CI now runs the focused suite. No ADB binary or attached device in local runtime; no real hardware metrics. No new dependencies, permissions, APK, or main/test branch changes.
