package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.net.Network
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import myicsee.app.R
import java.util.concurrent.atomic.AtomicLong

private const val EDGE_DP = 20

internal class VisionTarget(
    val camera: CameraProfile,
    val lens: Int,
    val frame: CameraVideoFrame,
    val clock: AtomicLong,
    val network: Network,
) {
    private val single = lens == 0 && !frame.region.split && !camera.hasSecondLens()

    fun supportsPan() = single && camera.hasOnvif()

    fun current(): Boolean =
        frame.isAttachedToWindow &&
            frame.isShown &&
            !frame.region.cropped &&
            CameraReachability.network(frame.context, camera) == network
}

internal class VisionOptions(
    val alerts: Boolean,
    val follow: Boolean,
)

/** Explicit, per-view opt-in. Creation is safe before Activity.onCreate. */
internal class PhoneVision(
    private val host: Activity,
    private val ended: () -> Unit = {},
) : AutoCloseable {
    private var dialog: AlertDialog? = null
    private var running: VisionSession? = null

    fun show(
        camera: CameraProfile,
        lens: Int,
        frame: CameraVideoFrame,
        clock: AtomicLong,
        network: Network?,
    ) {
        if (running != null) {
            close()
            ended()
            return
        }
        close()
        if (network == null || clock.get() < 0 || frame.region.cropped) {
            notice(R.string.vision_need_frame)
            ended()
            return
        }
        val target = VisionTarget(camera, lens, frame, clock, network)
        val alerts = check(R.string.vision_alerts)
        val follow = check(R.string.vision_follow)
        val form =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                val pad = LiveLayout.dp(host, EDGE_DP)
                setPadding(pad, 0, pad, 0)
                addView(text(R.string.vision_info))
                addNotificationChoice(this, alerts)
                if (target.supportsPan()) addView(follow) else addView(text(R.string.vision_no_motor))
            }
        dialog =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.vision_phone)
                .setView(ScrollView(host).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vision_start) { _, _ ->
                    dialog = null
                    start(target, VisionOptions(alerts.isChecked, follow.isChecked))
                }.show()
        dialog?.setOnDismissListener { dismissed ->
            if (dialog === dismissed) {
                dialog = null
                ended()
            }
        }
    }

    private fun addNotificationChoice(
        form: LinearLayout,
        alerts: CheckBox,
    ) {
        val notifications = CameraEventNotifications(host)
        if (notifications.allowed()) {
            form.addView(alerts)
        } else {
            form.addView(
                Button(host).apply {
                    setText(R.string.vision_grant)
                    isAllCaps = false
                    setOnClickListener {
                        close()
                        ended()
                        notifications.request(host)
                    }
                },
            )
        }
    }

    private fun text(id: Int) = TextView(host).apply { setText(id) }

    private fun check(id: Int) =
        CheckBox(host).apply {
            isSaveEnabled = false
            setText(id)
        }

    private fun start(
        target: VisionTarget,
        options: VisionOptions,
    ) {
        if (!target.current() || host.isFinishing || host.isInPictureInPictureMode) {
            notice(R.string.vision_need_frame)
            ended()
            return
        }
        val session =
            VisionSession(target, options) { previous ->
                if (running === previous) {
                    running = null
                    ended()
                }
            }
        running = session
        session.start()
    }

    private fun notice(id: Int) = Toast.makeText(host, id, Toast.LENGTH_SHORT).show()

    override fun close() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        val current = running
        running = null
        current?.close()
    }
}
