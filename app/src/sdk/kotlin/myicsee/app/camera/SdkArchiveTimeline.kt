package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R
import myicsee.core.AlarmKind
import myicsee.core.ObservationPolicy
import java.time.ZoneId

/** An inline selector beside the existing video surface. No second decoder or speculative downloads. */
internal class SdkArchiveTimeline(
    private val host: Activity,
    private val channel: Int,
    private val hour: SdkArchiveHour,
    private val play: (SdkMediaRange, Boolean) -> Unit,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val panel = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private var dialog: AlertDialog? = null
    private var closed = false
    private var enabled = true
    private var readFailed = false
    private var markers = emptyList<SdkArchiveHour.Marker>()
    private val display = TextView(host).apply {
        gravity = Gravity.CENTER
        textSize = 18f
    }
    private val seek = SeekBar(host).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        max = SdkArchiveHour.SECONDS - 1
        minimumHeight = LiveLayout.dp(host, 48)
        progress = hour.initial
        setKeyProgressIncrement(1)
        contentDescription = host.getString(R.string.sdk26a_desc)
        progressDrawable = ColorDrawable(Color.TRANSPARENT)
        splitTrack = false
        filterTouchesWhenObscured = true
    }
    private val controls = LinearLayout(host)
    private val lists = LinearLayout(host)
    private val preview = controls.button(R.string.sdk26a_preview) { run(true) }
    private val watch = controls.button(R.string.sdk26a_play) { run(false) }
    private val clips = lists.button(R.string.sdk24m_history) {
        choose(hour.intervals.map { it.label() }) { hour.second(hour.intervals[it].from) }
    }
    private val events = lists.button(R.string.my_events) {
        val records = markers
        val rows = records.map { item ->
            val kind = when (item.kind) {
                AlarmKind.HUMAN -> R.string.events_human
                AlarmKind.MOTION -> R.string.events_motion
                AlarmKind.OTHER -> R.string.events_other
            }
            val state = if (item.active) R.string.events_begin else R.string.events_end
            host.getString(R.string.sdk26a_marker, hour.label(item.offset), host.getString(kind), host.getString(state))
        }
        choose(rows) { records[it].offset }
    }
    private val legend = TextView(host)

    init {
        panel.addView(display)
        seek.background = Track()
        panel.addView(seek, MATCH_PARENT, WRAP_CONTENT)
        panel.addView(LinearLayout(host).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            for (step in 0..2) addView(TextView(host).apply {
                text = hour.label(step * 1800).take(5)
                gravity = when (step) {
                    0 -> Gravity.START
                    1 -> Gravity.CENTER
                    else -> Gravity.END
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        panel.addView(controls)
        panel.addView(lists)
        panel.addView(legend)
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar, value: Int, byUser: Boolean) = refresh()
            override fun onStartTrackingTouch(view: SeekBar) = Unit
            override fun onStopTrackingTouch(view: SeekBar) = Unit
        })
        clips.text = host.getString(R.string.sdk26a_segments, hour.intervals.size)
        refresh()
        loadMarkers()
    }

    private fun loadMarkers() {
        val cameraId = host.intent.getStringExtra(CloudRouter.ID) ?: return
        if (!ObservationPolicy.validCamera(cameraId)) return
        val app = host.applicationContext
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                CameraEventStore.load(app, cameraId, persistRetention = false)
            }
            if (closed || host.isDestroyed || host.isFinishing || cameraId != host.intent.getStringExtra(CloudRouter.ID)) {
                return@launch
            }
            if (result == null) {
                readFailed = true
                refresh()
                return@launch
            }
            markers = hour.markers(result, channel, System.currentTimeMillis(), ZoneId.systemDefault())
            events.text = host.getString(R.string.sdk26a_events, markers.size)
            seek.invalidate()
            refresh()
        }
    }

    private fun LinearLayout.button(label: Int, click: () -> Unit) = Button(host).also {
        addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        PlayerControls.style(it, 0, label, label == R.string.sdk26a_play)
        it.filterTouchesWhenObscured = true
        it.setOnClickListener { if (available()) click() }
    }

    private fun available() = !closed && enabled && panel.isShown && !host.isFinishing && !host.isDestroyed

    private fun choose(rows: List<String>, select: (Int) -> Int) {
        if (rows.isEmpty()) return
        dismiss()
        dialog = AlertDialog.Builder(host)
            .setItems(rows.toTypedArray()) { _, index ->
                if (available() && index in rows.indices) seek.progress = select(index)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun run(short: Boolean) {
        if (available()) hour.selected(seek.progress, short)?.let { play(it, short) }
    }

    fun allow(value: Boolean) {
        enabled = value
        refresh()
    }

    private fun refresh() {
        val offset = seek.progress
        val recorded = hour.selected(offset, false) != null
        display.text = host.getString(if (recorded) R.string.sdk26a_time else R.string.sdk26a_gap, hour.label(offset))
        seek.stateDescription = display.text
        seek.isEnabled = enabled
        clips.isEnabled = enabled && hour.intervals.isNotEmpty()
        events.visibility = if (markers.isEmpty()) View.GONE else View.VISIBLE
        events.isEnabled = enabled && markers.isNotEmpty()
        preview.isEnabled = recorded && enabled
        watch.isEnabled = recorded && enabled
        legend.setText(when {
            readFailed -> R.string.sdk24e_error
            markers.isEmpty() -> R.string.sdk26a_hint
            else -> R.string.sdk26a_legend
        })
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    override fun close() {
        closed = true
        dismiss()
        scope.cancel()
    }

    /** Native SeekBar keeps touch, keyboard and accessibility actions. The overlay paints data only. */
    private inner class Track : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dp = host.resources.displayMetrics.density
        override fun draw(canvas: Canvas) {
            val left = seek.paddingLeft.toFloat()
            val right = bounds.width() - seek.paddingRight.toFloat()
            if (right <= left) return
            val mid = bounds.height() / 2f
            fun x(offset: Int) = left + (right - left) * offset / SdkArchiveHour.SECONDS
            paint.color = 0xff405060.toInt()
            canvas.drawRoundRect(left, mid - 5 * dp, right, mid + 5 * dp, 4 * dp, 4 * dp, paint)
            paint.color = 0xff50dfcc.toInt()
            for (clip in hour.intervals) {
                val begin = hour.second(clip.from)
                val end = if (clip.to.hour == hour.start.hour) hour.second(clip.to) else SdkArchiveHour.SECONDS
                canvas.drawRect(x(begin), mid - 5 * dp, minOf(right, maxOf(x(end), x(begin) + 1)), mid + 5 * dp, paint)
            }
            paint.color = 0xffffbb63.toInt()
            for (marker in markers) {
                val center = x(marker.offset)
                canvas.drawRect(center - dp, mid - 16 * dp, center + dp, mid - 6 * dp, paint)
                canvas.drawCircle(center, mid - 16 * dp, 3 * dp, paint)
            }
        }

        override fun setAlpha(alpha: Int) = Unit
        override fun setColorFilter(filter: ColorFilter?) = Unit
        @Deprecated("Drawable opacity is no longer used")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
