package myicsee.app.camera

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import myicsee.app.R
import myicsee.core.TalkAdmission
import kotlin.concurrent.thread

/** Permission alone never starts transmission. Each clip needs explicit confirmation. */
internal class PreviewTalk(
    private val host: ComponentActivity,
    private val ui: LivePreviewUi,
    private val allowed: (CameraProfile) -> Boolean,
    private val beforeStart: () -> Unit,
    private val refresh: () -> Unit,
) : AutoCloseable {
    private var pending: CameraProfile? = null
    private var consent: AlertDialog? = null
    private var client: DvripLightingClient? = null
    private val requestPermission =
        host.registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
            ::permissionResult,
        )
    val active get() = client != null

    private fun granted() =
        host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun request(camera: CameraProfile) {
        if (!allowed(camera) || active || consent != null) return
        if (!granted()) {
            pending = camera
            requestPermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }
        consent =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.talk_start)
                .setMessage(R.string.talk_consent)
                .setPositiveButton(android.R.string.ok) { _, _ -> start(camera) }
                .setNegativeButton(android.R.string.cancel, null)
                .setOnDismissListener { if (consent === it) consent = null }
                .show()
    }

    private fun permissionResult(accepted: Boolean) {
        val camera = pending ?: return
        pending = null
        if (!accepted) {
            ui.status.setText(R.string.talk_denied)
        } else {
            Handler(Looper.getMainLooper()).post { if (granted()) request(camera) }
        }
    }

    fun clearPending() {
        pending = null
    }

    private fun start(camera: CameraProfile) {
        if (active || !allowed(camera) || !granted()) return
        beforeStart()
        val lease = TalkAdmission.shared.tryAcquire()
        if (lease == null) {
            ui.status.setText(R.string.playback_resources_busy)
            return
        }
        try {
            val current = DvripLightingClient(host, camera, false)
            client = current
            render(true)
            ui.status.setText(R.string.talk_connecting)
            thread(name = "MyICSee-talk") { transmit(current, camera, lease) }
        } catch (_: RuntimeException) {
            try {
                close()
            } finally {
                lease.close()
            }
            ui.status.setText(R.string.talk_failed)
        }
    }

    private fun transmit(
        current: DvripLightingClient,
        camera: CameraProfile,
        lease: TalkAdmission.Lease,
    ) {
        val sent =
            try {
                lease.use {
                    current.use {
                        val access = CameraVault.controlLogin(host, camera)
                        current.talk(access.user, access.password) {
                            host.runOnUiThread { if (client === current) ui.status.setText(R.string.talk_recording) }
                        }
                    }
                }
            } catch (_: Exception) {
                null
            }
        host.runOnUiThread {
            if (client !== current) return@runOnUiThread
            client = null
            render(false)
            if (sent == null && DvripFeedback.watch(ui.status, camera.host())) return@runOnUiThread
            ui.status.setText(if (sent == null || sent == 0) R.string.talk_failed else R.string.talk_sent)
        }
    }

    private fun render(recording: Boolean) {
        ui.talk.isSelected = recording
        ui.talk.setText(if (recording) R.string.talk_stop else R.string.quick_talk)
        ui.talk.contentDescription = host.getString(if (recording) R.string.talk_stop else R.string.talk_start)
        refresh()
    }

    override fun close() {
        consent?.dismiss()
        consent = null
        val old = client ?: return
        client = null
        // The worker retains its admission lease until the microphone has actually stopped.
        runCatching { old.close() }
        ui.status.setText(R.string.talk_stopped)
        render(false)
    }
}
