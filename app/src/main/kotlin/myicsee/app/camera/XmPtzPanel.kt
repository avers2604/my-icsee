package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Direction

/** The display can have one or more lenses, independent of the authenticated motor channels. */
internal class XmPtzPanel(
    private val host: Activity,
    private val camera: CameraProfile,
    private val back: Runnable,
    private val gestureSurface: View? = null,
    private val dualLens: Boolean = camera.hasSecondLens(),
    private val overlay: PtzOverlay? = null,
    private val lensState: (() -> PtzLensState)? = null,
    private val lensNumber: Int = 1,
) : AutoCloseable,
    PtzTouch.Motor {
    private val calibration = PtzCalibration(host, camera.id)
    private var tuning: AlertDialog? = null
    private lateinit var axes: Button
    private lateinit var limit: PtzShortRow
    private lateinit var target: TextView
    private var lenses: Button? = null
    private val actions = mutableListOf<Button>()
    private val touch = PtzTouch(this)
    private val refresh = Runnable(::refreshWait)
    private var consent: AlertDialog? = null
    private var session: XmPtzSession? = null
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var halt: Button
    private lateinit var retry: Button
    private var closed = false
    private var compatibility: Boolean? = null
    private lateinit var controls: XmPtzControls
    private var moving = false
    private var stopping = false
    private var problem = 0
    private var previousWait: String? = null

    fun choose(
        formPanel: LinearLayout,
        replaceOnvif: Runnable,
    ) {
        if (closed || session != null || consent != null) return
        if (DvripFeedback.status(host, camera.host()) != null) {
            replaceOnvif.run()
            render(formPanel)
            disconnected(null)
            return
        }
        val access = CameraVault.controlAccess(host, camera)
        val fields = ControlFields(host, camera, access.profile)
        fields.protectControl(access.unreadable)
        val compatible =
            CheckBox(host).apply {
                setText(R.string.dvrip_compat_mode)
                isChecked = compatibility ?: access.compatible
                fields.onReset {
                    compatibility = null
                    isChecked = false
                }
            }
        val form =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                addView(fields)
                addView(compatible)
            }
        val confirm =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.ptz_xm)
                .setMessage(host.getString(R.string.xm_motor_consent, camera.host()))
                .setView(ScrollView(host).apply { addView(form) })
                .setPositiveButton(R.string.ptz_xm_show, null)
                .setNegativeButton(android.R.string.cancel, null)
                .create()
        consent = confirm
        confirm.setOnDismissListener {
            fields.clear()
            consent = null
        }
        confirm.show()
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (closed || session != null || !fields.ready()) return@setOnClickListener
            compatibility = compatible.isChecked
            val client = DvripLightingClient(host, camera, compatible.isChecked)
            client.rememberOnSuccess(fields.remember())
            val events = SessionEvents()
            val next = events.connect(client, fields)
            session = next
            confirm.dismiss()
            replaceOnvif.run()
            render(formPanel)
            next.start()
        }
    }

    private inner class SessionEvents : XmPtzSession.Listener {
        lateinit var owner: XmPtzSession

        fun connect(
            client: DvripLightingClient,
            fields: ControlFields,
        ): XmPtzSession {
            owner =
                XmPtzSession(
                    client,
                    fields.user(),
                    fields.password(),
                    this,
                    dualLens,
                    XmPtzControls.load(host, camera.id),
                )
            return owner
        }

        private fun post(action: () -> Unit) {
            host.runOnUiThread {
                if (!closed && session === owner && !host.isFinishing) action()
            }
        }

        override fun ready() = post {
            controls.restore(owner)
            showMotor(owner)
        }

        override fun stopped(acknowledged: Boolean) =
            post {
                stopping = false
                moving = false
                display(owner, true)
                status.motion(overlay, if (acknowledged) R.string.ptz_stopped else R.string.ptz_xm_ready)
                touch.stopped(acknowledged)
            }

        override fun ended(failure: Exception?) = post { disconnected(failure) }
    }

    private fun display(owner: XmPtzSession, available: Boolean) {
        controls.display(owner, available)
        axes.isEnabled = available && owner.selection != null
        limit.toggle.isEnabled = axes.isEnabled
        limit.duration.isEnabled = axes.isEnabled
        lenses?.isEnabled = available
    }

    private fun showMotor(owner: XmPtzSession) {
        display(owner, true)
        val motor = owner.selection?.motor
        actions.forEach { button ->
            val direction = button.tag as? Direction
            button.isEnabled = motor != null && (direction == null || motor.allows(direction))
        }
        limit.visible(motor != null)
        target.visible(motor != null && lensState?.invoke()?.paired == true)
        if (motor == null) {
            status.setText(R.string.xm_motor_multiple)
            return
        }
        if (limit.parent == null) {
            panel.addView(limit, panel.indexOfChild(axes), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        limit.bind(calibration, PtzCalibration.xmKey(motor), touch) { tuning = it }
        target.text = host.getString(
            R.string.ptz23_target, host.getString(R.string.ptz23_video, lensNumber),
            host.getString(R.string.overlay_motor, motor.channel),
        )
        touch.attachVideo(gestureSurface)
        overlay?.bind(touch, halt, host.getString(R.string.overlay_motor, motor.channel))
        val hint = if (gestureSurface == null) R.string.ptz_xm_ready else R.string.ptz_swipe_hint
        status.text =
            if (dualLens) {
                host.getString(R.string.xm_motor_dual) + " " + host.getString(hint)
            } else {
                host.getString(hint)
            }
    }

    private fun render(formPanel: LinearLayout) {
        if (::status.isInitialized) status.removeCallbacks(refresh)
        panel = formPanel
        panel.removeAllViews()
        actions.clear()
        val heading = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
        panel.addView(heading, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        LiveLayout.panHeading(heading, R.string.ptz_xm_title, back)
        status = TextView(host)
        LiveLayout.hint(status)
        status.setText(R.string.xm_motor_read)
        controls =
            XmPtzControls(host, camera.id, panel) { owner ->
                if (!closed && session === owner) showMotor(owner)
            }
        target = TextView(host)
        LiveLayout.hint(target)
        target.visible(false)
        panel.addView(target, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        halt = touch.install(panel, actions)
        actions.forEach { it.isEnabled = false }
        panel.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        limit = PtzShortRow(host)
        axes = Button(host)
        panel.addView(axes, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        PlayerControls.tile(axes, 0, R.string.ptz20_axes)
        axes.isEnabled = false
        axes.setOnClickListener {
            val motor = session?.selection?.motor ?: return@setOnClickListener
            if (closed || moving || stopping) return@setOnClickListener
            tuning = calibration.edit(host, PtzCalibration.xmKey(motor), motor)
        }
        lenses = lensState?.let { state ->
            Button(host).also { button ->
                panel.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                PlayerControls.tile(button, 0, R.string.ptz20_lenses)
                button.setOnClickListener {
                    if (closed || moving || stopping) return@setOnClickListener
                    val key = session?.selection?.motor?.let(PtzCalibration::xmKey) ?: "xm"
                    tuning = state().dialog(host, calibration, key, state)
                }
            }
        }
    }

    private fun disconnected(failure: Exception?) {
        session = null
        tuning?.dismiss()
        axes.visibility = View.GONE
        limit.visible(false)
        target.visible(false)
        lenses?.isEnabled = true
        controls.hide()
        overlay?.clear()
        touch.dispose()
        stopping = false
        moving = false
        actions.forEach { it.isEnabled = false }
        (halt.parent as View).visibility = View.GONE
        problem =
            when (failure) {
                is XmPtzSession.Unconfirmed -> R.string.ptz_xm_uncertain
                is XmPtzRouting.Unknown -> R.string.xm_motor_unknown
                null, is DvripLightingClient.Cooldown -> R.string.ptz_reopen
                is DvripLightingClient.LoginDenied -> R.string.dvrip_denied
                else -> R.string.ptz_xm_offline
            }
        overlay?.warn(problem)
        retry = Button(host)
        panel.addView(retry, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        PlayerControls.tile(retry, 0, R.string.ptz_xm_show)
        retry.setOnClickListener { choose(panel) {} }
        refreshWait()
    }

    private fun refreshWait() {
        if (closed || session != null) return
        val wait = DvripFeedback.status(host, camera.host())
        retry.isEnabled = wait == null
        status.accessibilityLiveRegion =
            if (wait == null || previousWait == null) {
                View.ACCESSIBILITY_LIVE_REGION_POLITE
            } else {
                View.ACCESSIBILITY_LIVE_REGION_NONE
            }
        previousWait = wait
        if (wait == null) {
            status.setText(problem)
        } else {
            status.text = wait
            status.postDelayed(refresh, REFRESH_MS)
        }
    }

    override fun start(direction: Direction): Boolean {
        if (closed || moving || stopping) return false
        val current = session ?: return false
        val motor = current.selection?.motor ?: return false
        val command = calibration.axes(PtzCalibration.xmKey(motor)).apply(direction)
        if (!current.press(command)) return false
        moving = true
        display(current, false)
        status.motion(overlay, R.string.ptz_drag_active)
        return true
    }

    override fun release() {
        val current = session ?: return
        if (!moving || stopping) return
        stopping = true
        current.release()
        status.motion(overlay, R.string.ptz_stopping)
    }

    override fun stop() {
        val current = session ?: return
        if (closed || stopping || current.selection == null) return
        stopping = true
        display(current, false)
        current.stop()
        status.motion(overlay, R.string.ptz_stopping)
    }

    fun focusLost() = touch.release()

    override fun close() {
        closed = true
        touch.dispose()
        if (::controls.isInitialized) controls.hide()
        if (::status.isInitialized) status.removeCallbacks(refresh)
        tuning?.dismiss()
        consent?.dismiss()
        session?.close()
        session = null
    }

    private companion object {
        const val REFRESH_MS = 1000L
    }
}
