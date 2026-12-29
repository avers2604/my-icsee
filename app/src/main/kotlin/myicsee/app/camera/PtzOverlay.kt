package myicsee.app.camera

import android.content.Context
import android.text.TextUtils
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import myicsee.app.R

/** Moves the existing five keys only. Video surfaces, motor session and selected channel stay put. */
internal class PtzOverlay(
    private val context: Context,
    private val streamStatus: TextView,
) {
    val stage = FrameLayout(context)
    val toggle = Button(context)
    val badge = TextView(context)
    private var focused = false
    private var floating: Floating? = null
    private var lens = ""
    private val dock = PtzDock(stage) { floating?.touch?.release() }

    init {
        toggle.visible(false)
        badge.visible(false)
        badge.setSingleLine()
        badge.ellipsize = TextUtils.TruncateAt.END
        badge.textSize = LABEL_SP
        badge.setTextColor(LiveLayout.ACCENT)
        badge.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun selectLens(number: Int?) {
        lens = number?.let { context.getString(R.string.overlay_lens, it) }.orEmpty()
    }

    fun bind(
        touch: PtzTouch,
        halt: Button,
        title: String,
    ) {
        clear()
        floating = Floating(touch, halt.parent as FrameLayout, title)
        if (focused) floating?.show()
    }

    fun clear() {
        floating?.restore()
        floating = null
        updateHeader(false)
    }

    fun focus(value: Boolean) {
        focused = value
        if (value) floating?.show() else floating?.restore()
    }

    /** Return false when setup or an explicit channel choice is still needed. */
    fun toggle(): Boolean {
        val dial = floating ?: return false
        if (!dial.touch.live) return false
        if (dial.ring.parent === stage) dial.restore(mute = true) else dial.show()
        return true
    }

    fun motion(
        @StringRes label: Int,
    ) {
        floating?.let {
            it.notice = label
            it.report()
        }
    }

    /** The normal PTZ error line is off screen in this mode. */
    fun warn(
        @StringRes message: Int,
    ) {
        if (focused) Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    private fun updateHeader(show: Boolean) {
        badge.visible(show)
        streamStatus.visible(!show)
        toggle.isSelected = show
        toggle.contentDescription = context.getString(if (show) R.string.overlay_hide else R.string.overlay_show)
    }

    private inner class Floating(
        val touch: PtzTouch,
        val ring: FrameLayout,
        val title: String,
    ) {
        val parent = ring.parent as LinearLayout
        val index = parent.indexOfChild(ring)
        val original = ring.layoutParams
        val video = touch.surface
        var notice: Int = 0

        fun show() {
            if (!touch.live || ring.parent !== parent) return
            touch.release()
            touch.attachVideo(video)
            parent.removeView(ring)
            PtzPad.compact(ring, true)
            dock.show(ring)
            updateHeader(true)
            report()
        }

        fun report() {
            if (ring.parent !== stage) return
            val label =
                when (notice) {
                    R.string.ptz_drag_active -> context.getString(R.string.overlay_release)
                    R.string.ptz_stopping -> context.getString(notice)
                    else -> if (touch.shortHold) {
                        context.getString(R.string.ptz23_caption, title, touch.duration.ms)
                    } else title
                }
            badge.text = context.getString(R.string.overlay_caption, lens, label)
            badge.contentDescription =
                if (notice == 0) {
                    badge.text
                } else {
                    context.getString(R.string.overlay_description, lens, title, context.getString(notice))
                }
        }

        fun restore(mute: Boolean = false) {
            touch.release()
            touch.attachVideo(if (mute) null else video)
            if (ring.parent !== stage) return
            dock.hide()
            PtzPad.compact(ring, false)
            parent.addView(ring, index.coerceAtMost(parent.childCount), original)
            updateHeader(false)
        }
    }

    private companion object {
        const val LABEL_SP = 12f
    }
}

internal fun TextView.motion(
    overlay: PtzOverlay?,
    @StringRes label: Int,
) {
    setText(label)
    overlay?.motion(label)
}
