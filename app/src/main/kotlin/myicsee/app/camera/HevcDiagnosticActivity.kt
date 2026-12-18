package myicsee.app.camera

import android.content.pm.ApplicationInfo
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import myicsee.app.AppearanceRead
import myicsee.app.AppearanceStore
import myicsee.app.MyICSeeTheme
import myicsee.core.HomeTheme
import myicsee.core.LoginGate
import myicsee.core.ObservationAdmission
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind

private const val MAX_LOGIN_HOSTS = 32

/** Explicit debug-only, primary-lens diagnostic. Intent contains only a saved record ID. */
internal class HevcDiagnosticActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            finish()
            return
        }
        val id = intent.getStringExtra(CameraPreviewActivity.EXTRA_ID)
        if (!CameraProfile.idValid(id)) {
            finish()
            return
        }
        val cameraId = checkNotNull(id)
        val appearance = AppearanceStore(applicationContext)
        setContent {
            val read by appearance.state.collectAsStateWithLifecycle(initialValue = AppearanceRead.Loading)
            val theme = (read as? AppearanceRead.Ready)?.settings?.theme ?: HomeTheme.SYSTEM
            MyICSeeTheme(theme.dark(isSystemInDarkTheme())) {
                HevcDiagnosticScreen(this, { surface, extended, released ->
                    player(cameraId, surface, extended, released)
                }, onBack = { finish() })
            }
        }
    }

    private fun player(
        cameraId: String,
        surface: android.view.Surface,
        extended: Boolean,
        released: () -> Unit,
    ): HevcDiagnosticCameraPlayer? {
        if (isFinishing || isDestroyed || !surface.isValid) return null
        val lease = PlaybackAdmission.shared.tryAcquire(PlaybackKind.HEVC_DIAGNOSTIC) ?: return null
        val observationLease = ObservationAdmission.shared.tryDiagnostic()
        return if (observationLease == null) {
            lease.close()
            null
        } else {
            var handedOff = false
            try {
                // Re-read the approved vault record on each explicit start.
                val profile = CameraVault(this).read(cameraId)
                val network = profile?.let { CameraReachability.network(this, it) }
                val login = profile?.let { loginForHost(it.host()) }
                if (profile == null || network == null || login == null) {
                    null
                } else {
                    HevcDiagnosticCameraPlayer(
                        HevcLanProbe(applicationContext, network, profile, login),
                        surface,
                        extended = extended,
                        onReleased = {
                            observationLease.close()
                            lease.close()
                            released()
                        },
                    ).also { handedOff = true }
                }
            } finally {
                if (!handedOff) {
                    observationLease.close()
                    lease.close()
                }
            }
        }
    }

    companion object {
        // Process-scoped diagnostic gate; never retain passwords, profiles or Activities.
        // Fail closed rather than evict a rejected host; a fresh process resets this map.
        private val logins = mutableMapOf<String, LoginGate>()

        @Synchronized private fun loginForHost(host: String): LoginGate? =
            logins[host] ?: if (logins.size >= MAX_LOGIN_HOSTS) {
                null
            } else {
                LoginGate(
                    SystemClock::elapsedRealtime,
                ).also { logins[host] = it }
            }
    }
}
