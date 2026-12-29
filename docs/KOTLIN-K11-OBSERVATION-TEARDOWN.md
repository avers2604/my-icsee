# K11.4–K11.5 — observation worker ownership and benchmark plugin repair

Historical implementation notes. See [β20 camera events and recording lookup](MOBILE-BACKGROUND-OBSERVATION.md) for the current behavior.

Parent 1884a6078f7df38b41fc4e7c7d269da61cf5b571.

## Benchmark CI failure
Run 49401096609 failed before metadata/manifest validation: com.android.test plugin already on classpath with unknown version. Python manifest tests all six passed. Register android.test alias in root plugins with apply false, sharing existing AGP 8.7.3. No new plugin version, no ordinary APK build. Optional task graph/manifest/compile remains to be verified in the next CI; no device run or generated profile.

## Observation ownership
ObservationAdmission is a process-wide atomic lease for the background observation worker or explicit HEVC diagnostic. Cancellation does not clear activeCameraId while worker cleanup is pending. Service acquires before foreground/worker launch; startup failure releases reservation; normal or cancelled worker closes client then main completion releases token, including when service already stopped. Stale token close cannot release another owner. Explicit diagnostic acquires playback and observation tokens before reading profile; rolls both back on failure, releases both after worker teardown. UI launch checks are advisory; actual acquisition decides races. No credentials in the gate. Retains only saved UUID for observation and anonymous token for diagnosis. Existing 300s observation limit, no automatic restart, notification behavior retained. Ordinary Media3 playback and manual foreground controls/events are not made mutually exclusive by this gate; this is not a global login/connection manager. Notification/UI service behavior and vendor close latency require actual device tests.

## Verification
Local RED: unresolved ObservationAdmission. GREEN: compiled Kotlin implementation, policy and regression fixture with kotlinc; test passed, including invalid ID, mutual exclusion during retained ownership, stale close, and 10 simultaneous mixed requests. Local git blob hashes implementation c7fdb27e5cd18499cc2bfa2e594b1c5d754c0bdf, test 2415f9c6c575d176c83987d03aaa32c1c1b012e3, existing ObservationPolicy 5898cb98ef7f115588968ad006e09f18b437c017. Full Android/Gradle and optional benchmark CI pending. No APK, permissions, dependencies or changes to main/first APK branch. No measured performance or energy improvement.
