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

/** One confirmed channel for deliberate movements of the first physical lens. */
internal class XmPtzPanel(
    private val host: Activity,
    private val camera: CameraProfile,
    private val back: Runnable,
) : AutoCloseable,
    PtzTouch.Motor {
    private val actions = mutableListOf<Button>()
    private val touch = PtzTouch(this)
    private val refresh = Runnable(::refreshWait)
    private var consent: AlertDialog? = null
    private var session: XmPtzSession? = null
    private lateinit var status: TextView
    private lateinit var panel: LinearLayout
    private lateinit var dial: View
    private lateinit var retry: Button
    private var closed = false
    private var compatibility = false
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
        val fields = ControlFields(host, camera, CameraVault.controlLogin(host, camera))
        val compatible =
            CheckBox(host).apply {
                setText(R.string.dvrip_compat_mode)
                isChecked = compatibility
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
                .setMessage(host.getString(R.string.ptz_xm_consent, camera.host()))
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
            val client = DvripLightingClient(host, camera, compatibility)
            client.rememberOnSuccess(fields.remember())
            val events = SessionEvents()
            val next = XmPtzSession(client, fields.user(), fields.password(), events)
            session = next
            events.owner = next
            confirm.dismiss()
            replaceOnvif.run()
            render(formPanel)
            next.start()
        }
    }

    private inner class SessionEvents : XmPtzSession.Listener {
        lateinit var owner: XmPtzSession

        private fun post(action: () -> Unit) {
            host.runOnUiThread {
                if (!closed && session === owner && !host.isFinishing) action()
            }
        }

        override fun ready() =
            post {
                actions.forEach { it.isEnabled = true }
                status.setText(R.string.ptz_xm_ready)
            }

        override fun stopped(acknowledged: Boolean) =
            post {
                touch.clear()
                stopping = false
                moving = false
                status.setText(if (acknowledged) R.string.ptz_stopped else R.string.ptz_xm_ready)
            }

        override fun ended(failure: Exception?) = post { disconnected(failure) }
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
        status.setText(R.string.ptz_connecting)
        dial = touch.install(panel, actions).parent as View
        actions.forEach { it.isEnabled = false }
        panel.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun disconnected(failure: Exception?) {
        session = null
        touch.clear()
        stopping = false
        moving = false
        actions.forEach { it.isEnabled = false }
        dial.visibility = View.GONE
        problem =
            when (failure) {
                is XmPtzSession.Unconfirmed -> R.string.ptz_xm_uncertain
                null, is DvripLightingClient.Cooldown -> R.string.ptz_reopen
                is DvripLightingClient.LoginDenied -> R.string.dvrip_denied
                else -> R.string.ptz_xm_offline
            }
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
        if (session?.press(direction) != true) return false
        moving = true
        status.setText(R.string.ptz_holding)
        return true
    }

    override fun release() {
        val current = session ?: return
        if (!moving || stopping) return
        stopping = true
        current.release()
        status.setText(R.string.ptz_stopping)
    }

    override fun stop() {
        val current = session ?: return
        if (closed || stopping) return
        stopping = true
        current.stop()
        status.setText(R.string.ptz_stopping)
    }

    fun focusLost() = touch.release()

    override fun close() {
        closed = true
        touch.release()
        if (::status.isInitialized) status.removeCallbacks(refresh)
        consent?.dismiss()
        session?.close()
        session = null
    }

    private companion object {
        const val REFRESH_MS = 1000L
    }
}
