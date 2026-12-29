package myicsee.app.camera

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import androidx.annotation.StringRes
import myicsee.app.R

private const val STOP_COLOR = 0xffff928b.toInt()
private const val FALLBACK_GAP_DP = 6

/** The two lenses can share one header. A retired session must not hide a newer stop action. */
internal class VisionStop(
    private val frame: CameraVideoFrame,
) : AutoCloseable {
    private var button: Button? = null
    private var fallback = false

    fun show(cancel: () -> Unit) {
        close()
        val header = frame.visionStop
        fallback = header == null
        val control = header ?: fallbackButton()
        if (header != null) {
            PlayerControls.iconButton(control, R.drawable.ic_vision_stop, R.string.vision_loading)
            control.compoundDrawableTintList = ColorStateList.valueOf(STOP_COLOR)
        }
        button = control
        control.tag = this
        control.setOnClickListener { cancel() }
        control.isEnabled = true
        describe(R.string.vision_loading)
        control.visibility = View.VISIBLE
    }

    private fun fallbackButton(): Button {
        val gap = LiveLayout.dp(frame.context, FALLBACK_GAP_DP)
        val layout = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START)
        layout.setMargins(gap, gap, gap, gap)
        val local = Button(frame.context).apply { isAllCaps = false }
        frame.addView(local, layout)
        return local
    }

    fun describe(
        @StringRes label: Int,
    ) {
        val control = button ?: return
        if (control.tag !== this) return
        val title = control.context.getString(label)
        control.contentDescription = title
        control.tooltipText = title
        if (fallback) control.text = title
    }

    override fun close() {
        val control = button ?: return
        button = null
        if (control.tag !== this) return
        control.setOnClickListener(null)
        control.tag = null
        control.contentDescription = null
        control.tooltipText = null
        control.visibility = View.GONE
        if (fallback) frame.removeView(control)
    }
}
