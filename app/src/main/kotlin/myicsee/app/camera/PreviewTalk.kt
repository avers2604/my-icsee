package myicsee.app.camera

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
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
    private var armed: CameraProfile? = null
    private var pointer = -1
    private val expire = Runnable {
        if (armed != null) {
            clearArm()
            ui.status.setText(R.string.ptz20_hold_expired)
        }
    }
    private val requestPermission =
        host.registerForActivityResult(
            ActivityResultContracts.RequestPermission(),
            ::permissionResult,
        )
    val active get() = client != null

    init {
        attachHold()
    }

    /** The neutral consent option authorizes the next press only. Plain taps still use onClick. */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachHold() {
        ui.talk.setOnTouchListener { view, event ->
            val camera = armed
            if (event.actionMasked == MotionEvent.ACTION_DOWN && camera != null) {
                clearArm()
                if (event.pointerCount == 1 && host.hasWindowFocus() && event.isInside(view.width, view.height)) {
                    start(camera)
                    if (active) {
                        pointer = event.getPointerId(0)
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                        view.isPressed = true
                    }
                }
                true
            } else if (pointer >= 0) {
                if (event.actionMasked != MotionEvent.ACTION_MOVE ||
                    event.pointerCount != 1 || event.getPointerId(0) != pointer ||
                    !event.isInside(view.width, view.height)
                ) close()
                true
            } else {
                false
            }
        }
    }

    private fun MotionEvent.isInside(width: Int, height: Int) =
        x in 0f..<width.toFloat() && y in 0f..<height.toFloat() &&
            flags and (MotionEvent.FLAG_WINDOW_IS_OBSCURED or MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) == 0

    private fun arm(camera: CameraProfile) {
        if (active || !allowed(camera) || !granted()) return
        armed = camera
        ui.talk.setText(R.string.ptz20_hold_mic)
        ui.talk.contentDescription = host.getString(R.string.ptz20_hold_mic)
        ui.status.setText(R.string.ptz20_hold_tip)
        ui.talk.postDelayed(expire, 12_000L)
    }

    private fun clearArm() {
        if (armed == null) return
        ui.talk.removeCallbacks(expire)
        armed = null
        ui.talk.setText(R.string.quick_talk)
        ui.talk.contentDescription = host.getString(R.string.talk_start)
    }

    private fun resetPointer() {
        if (pointer < 0) return
        pointer = -1
        ui.talk.isPressed = false
        ui.talk.parent?.requestDisallowInterceptTouchEvent(false)
    }

    fun focusLost() {
        if (pointer >= 0 || armed != null) close()
    }

    private fun granted() =
        host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun request(camera: CameraProfile) {
        if (!allowed(camera) || active || consent != null) return
        clearArm()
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
                .setNeutralButton(R.string.ptz20_hold_option) { _, _ -> arm(camera) }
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
        var failure = R.string.talk_failed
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
            } catch (review: ControlReviewRequired) {
                failure = cameraError(review, R.string.talk_failed)
                null
            } catch (_: Exception) {
                null
            }
        host.runOnUiThread {
            if (client !== current) return@runOnUiThread
            client = null
            resetPointer()
            render(false)
            if (sent == null && DvripFeedback.watch(ui.status, camera.host())) return@runOnUiThread
            ui.status.setText(if (sent == null || sent == 0) failure else R.string.talk_sent)
        }
    }

    private fun render(recording: Boolean) {
        ui.talk.isSelected = recording
        ui.talk.setText(if (recording) R.string.talk_stop else R.string.quick_talk)
        ui.talk.contentDescription = host.getString(if (recording) R.string.talk_stop else R.string.talk_start)
        refresh()
    }

    override fun close() {
        clearArm()
        resetPointer()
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
