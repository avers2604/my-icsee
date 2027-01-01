package myicsee.app.camera

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R
import myicsee.core.DvripAttemptGuard
import myicsee.core.ObservationAdmission

/** Read-only feedback. Refreshing a label never repeats a login or a camera command. */
internal object DvripFeedback {
    private const val REFRESH_MS = 1000L
    private const val LOCKED = 205

    @JvmStatic
    fun status(
        context: Context,
        host: String,
    ): String? {
        val result = DvripLightingClient.loginStatus(context, host)
        if (result.state == DvripAttemptGuard.State.ACTIVE) {
            val label =
                if (ObservationAdmission.shared.observing(null, host)) {
                    R.string.events_bg_blocking
                } else {
                    DvripLightingClient.busyMessage(host) ?: R.string.dvrip_session_active
                }
            return context.getString(label)
        }
        return describe(Strings(context::getString), result)
    }

    fun interface Strings {
        fun getString(
            resource: Int,
            vararg args: Any,
        ): String
    }

    @JvmStatic
    fun describe(
        strings: Strings,
        result: DvripAttemptGuard.Status,
    ): String? =
        when (result.state) {
            DvripAttemptGuard.State.READY -> null
            DvripAttemptGuard.State.ACTIVE -> strings.getString(R.string.dvrip_session_active)
            DvripAttemptGuard.State.NETWORK_ERROR ->
                strings.getString(R.string.dvrip_login_incomplete, result.remainingSeconds)
            DvripAttemptGuard.State.DENIED -> {
                val code = result.code
                when (code) {
                    null -> strings.getString(R.string.dvrip_denied)
                    -1 -> strings.getString(R.string.dvrip_sdk_pause, result.remainingSeconds)
                    LOCKED -> strings.getString(R.string.dvrip_login_locked, code, result.remainingSeconds)
                    else -> strings.getString(R.string.dvrip_login_refused, code, result.remainingSeconds)
                }
            }
            DvripAttemptGuard.State.CAPACITY -> strings.getString(R.string.dvrip_session_capacity)
        }

    /** Keep editable credentials and the selected date available while waiting. */
    @JvmStatic
    fun form(
        form: LinearLayout,
        host: String,
        vararg actions: View,
    ) {
        val hint = TextView(form.context)
        if (observe(hint, host, actions)) form.addView(hint, 0)
    }

    @JvmStatic
    fun failure(
        dialog: AlertDialog?,
        host: String,
    ) {
        dialog?.findViewById<TextView>(android.R.id.message)?.let { watch(it, host) }
    }

    @JvmStatic
    fun watch(
        label: TextView,
        host: String,
        vararg actions: View,
    ): Boolean = observe(label, host, actions)

    private fun observe(
        label: TextView,
        host: String,
        actions: Array<out View>,
    ): Boolean {
        val text = status(label.context, host) ?: return false
        if (actions.isEmpty() && text.contentEquals(label.text)) return true
        label.text = text
        for (action in actions) action.isEnabled = false
        val locked = DvripLightingClient.loginStatus(label.context, host).code == LOCKED
        val countdown = Countdown(label, host, actions, text, locked)
        label.addOnAttachStateChangeListener(countdown)
        if (label.isAttachedToWindow) countdown.onViewAttachedToWindow(label)
        return true
    }

    private class Countdown(
        private val label: TextView,
        private val host: String,
        private val actions: Array<out View>,
        private var last: String,
        private val locked: Boolean,
    ) : Runnable,
        View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) {
            view.postDelayed(this, REFRESH_MS)
        }

        override fun onViewDetachedFromWindow(view: View) {
            view.removeCallbacks(this)
            view.removeOnAttachStateChangeListener(this)
        }

        override fun run() {
            // A new task or screen may have taken ownership of the same status label.
            if (!last.contentEquals(label.text)) {
                label.removeOnAttachStateChangeListener(this)
                return
            }
            val text = status(label.context, host)
            if (text == null) {
                label.setText(if (locked) R.string.control30_locked_end else R.string.dvrip_login_ready)
                for (action in actions) action.isEnabled = true
                label.removeOnAttachStateChangeListener(this)
                return
            }
            if (last != text) label.text = text
            last = text
            label.postDelayed(this, REFRESH_MS)
        }
    }
}
