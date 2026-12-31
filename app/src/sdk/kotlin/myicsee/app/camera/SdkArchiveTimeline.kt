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
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.HorizontalScrollView
import android.widget.ListView
import androidx.core.widget.doAfterTextChanged
import java.time.LocalDateTime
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
    private val shots: ArchiveShots = ArchiveShots(),
    private val navigate: ((LocalDateTime, Boolean) -> Unit)? = null,
    private val play: (SdkMediaRange, Boolean) -> Unit,
) : AutoCloseable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val panel = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private var dialog: AlertDialog? = null
    private var closed = false
    private var enabled = true
    private var readFailed = false
    private var markers = emptyList<SdkArchiveHour.Marker>()
    private val scale = ArchiveScale(hour.duration, hour.initial)
    private var moving = false
    private val ticks = (0..2).map { TextView(host) }
    private val camera = host.intent?.getStringExtra(CloudRouter.ID)?.takeIf(ObservationPolicy::validCamera)
    private val key = "$camera.sdmarks28.$channel"
    private val preferences = host.getSharedPreferences("viewer17", 0)
    private val favorites = if (camera == null) mutableSetOf() else
        preferences.getStringSet(key, emptySet()).orEmpty().take(100)
            .mapNotNull { runCatching { LocalDateTime.parse(it) }.getOrNull() }.toMutableSet()
    private val display = TextView(host).apply {
        gravity = Gravity.CENTER
        textSize = 18f
    }
    private val seek = SeekBar(host).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        max = scale.span - 1
        minimumHeight = LiveLayout.dp(host, 48)
        progress = hour.initial
        setKeyProgressIncrement(1)
        contentDescription = host.getString(R.string.arc28_desc)
        progressDrawable = ColorDrawable(Color.TRANSPARENT)
        splitTrack = false
        filterTouchesWhenObscured = true
    }
    private val controls = LinearLayout(host)
    private val lists = LinearLayout(host)
    private val tools = LinearLayout(host)
    private val step = LinearLayout(host).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
    private val shelf = LinearLayout(host)
    private val strip = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        addView(shelf)
        contentDescription = host.getString(R.string.arc28_shots)
    }
    private val period = tools.button(if (hour.daily) R.string.arc28_hours else R.string.arc28_day) {
        navigate?.invoke(moment(), !hour.daily)
    }
    private val star = tools.button(R.string.arc28_star) {
        val time = moment()
        if (!favorites.remove(time)) {
            if (favorites.size >= 100) {
                android.widget.Toast.makeText(host, R.string.arc28_full, android.widget.Toast.LENGTH_LONG).show()
                return@button
            }
            favorites.add(time)
        }
        preferences.edit().putStringSet(key, favorites.mapTo(mutableSetOf()) { it.toString() }).apply()
        refresh()
    }
    private val saved = tools.button(R.string.arc28_saved) {
        val points = favorites.sortedDescending()
        browse(points.map { it.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss")) }) { i ->
            jump(points[i])
        }
    }
    private val left = step.button(R.string.arc28_stepback) { scale.move(-1); sync() }
    private val zoom = step.button(R.string.arc28_zoom) {
        val levels = listOf(86400, 3600, 600, 60).filter { it <= scale.total }
        scale.center(levels[(levels.indexOf(scale.span) + 1) % levels.size])
        sync()
    }
    private val right = step.button(R.string.arc28_stepnext) { scale.move(1); sync() }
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
            host.getString(R.string.sdk26a_marker, hour.label(item.offset), host.getString(item.signal?.visionTitle() ?: kind), host.getString(state))
        }
        choose(rows) { records[it].offset }
    }
    private val legend = TextView(host)

    init {
        panel.addView(step)
        for ((control, label) in listOf(left to R.string.arc28_stepback, right to R.string.arc28_stepnext)) {
            control.contentDescription = host.getString(label)
            control.text = if (control === left) "‹" else "›"
            control.layoutParams = LinearLayout.LayoutParams(LiveLayout.dp(host, 54), WRAP_CONTENT)
        }
        panel.addView(display)
        seek.background = Track()
        panel.addView(seek, MATCH_PARENT, WRAP_CONTENT)
        panel.addView(LinearLayout(host).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            for (step in 0..2) addView(ticks[step].apply {
                gravity = when (step) {
                    0 -> Gravity.START
                    1 -> Gravity.CENTER
                    else -> Gravity.END
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        })
        panel.addView(controls)
        panel.addView(lists)
        panel.addView(tools)
        panel.addView(strip, MATCH_PARENT, WRAP_CONTENT)
        panel.addView(legend)
        period.visible(navigate != null)
        star.visible(camera != null)
        saved.visible(camera != null)
        if (hour.daily) panel.addView(TextView(host).apply { setText(R.string.arc28_dayhint) })
        showShots()
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar, value: Int, byUser: Boolean) {
                if (!moving) {
                    scale.select(scale.start + value)
                    refresh()
                }
            }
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

    fun showShots() {
        shelf.removeAllViews()
        if (closed) return
        val rows = shots.items()
        strip.visible(rows.isNotEmpty())
        for ((time, image) in rows) {
            val label = time.format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm:ss"))
            shelf.addView(LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val width = LiveLayout.dp(host, 125)
                addView(ImageView(host).apply { setImageBitmap(image) }, width, LiveLayout.dp(host, 70))
                addView(TextView(host).apply { text = label })
                contentDescription = label
                isFocusable = true
                setOnClickListener { if (available()) jump(time) }
            })
        }
    }

    private fun moment() = hour.start.plusSeconds(scale.cursor.toLong())

    private fun jump(time: LocalDateTime) {
        val second = hour.second(time)
        if (time >= hour.start && time < hour.start.plusSeconds(hour.duration.toLong())) {
            scale.select(second)
            sync()
        } else navigate?.invoke(time, hour.daily)
    }

    private fun sync() {
        moving = true
        seek.max = scale.span - 1
        seek.progress = scale.relative
        seek.setKeyProgressIncrement(1)
        moving = false
        seek.invalidate()
        refresh()
    }

    private fun choose(rows: List<String>, select: (Int) -> Int) = browse(rows) {
        scale.select(select(it))
        sync()
    }

    private fun browse(rows: List<String>, choose: (Int) -> Unit) {
        if (rows.isEmpty()) return
        dismiss()
        val search = EditText(host).apply { setHint(R.string.arc28_pick); setSingleLine() }
        val list = ListView(host)
        val empty = TextView(host).apply { setText(R.string.arc28_empty); gravity = Gravity.CENTER }
        val content = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = LiveLayout.dp(host, 12)
            setPadding(pad, pad, pad, pad)
            addView(search)
            addView(empty)
            addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        var indices = rows.indices.toList()
        fun filter(query: String) {
            indices = rows.indices.filter { rows[it].contains(query.trim(), ignoreCase = true) }
            list.adapter = ArrayAdapter(host, android.R.layout.simple_list_item_1, indices.map { rows[it] })
            empty.visible(indices.isEmpty())
        }
        filter("")
        search.doAfterTextChanged { filter(it.toString()) }
        list.setOnItemClickListener { _, _, position, _ ->
            val index = indices.getOrNull(position) ?: return@setOnItemClickListener
            if (available()) {
                dismiss()
                choose(index)
            }
        }
        dialog = AlertDialog.Builder(host).setView(content)
            .setNegativeButton(android.R.string.cancel, null).show().apply {
                window?.setLayout(MATCH_PARENT, (host.resources.displayMetrics.heightPixels * .72f).toInt())
            }
    }

    private fun run(short: Boolean) {
        if (available()) hour.selected(scale.cursor, short)?.let { play(it, short) }
    }

    fun allow(value: Boolean) {
        enabled = value
        refresh()
    }

    private fun refresh() {
        val offset = scale.cursor
        val recorded = hour.selected(offset, false) != null
        display.text = host.getString(if (recorded) R.string.sdk26a_time else R.string.sdk26a_gap, hour.label(offset))
        seek.stateDescription = display.text
        val level = when (scale.span) {
            60 -> R.string.arc28_one
            600 -> R.string.arc28_ten
            3600 -> R.string.arc28_hour
            else -> R.string.arc28_day
        }
        zoom.text = host.getString(R.string.arc28_zoom, host.getString(level))
        zoom.isEnabled = enabled
        left.isEnabled = enabled && scale.start > 0
        right.isEnabled = enabled && scale.start + scale.span < scale.total
        for (i in ticks.indices) {
            val end = scale.start + i * scale.span / 2
            ticks[i].text = if (end == 86400) "24:00" else hour.label(end).take(if (scale.span < 3600) 8 else 5)
        }
        period.isEnabled = enabled
        val isStarred = moment() in favorites
        star.setText(if (isStarred) R.string.arc28_remove else R.string.arc28_star)
        star.isEnabled = enabled && (recorded || isStarred)
        saved.text = host.getString(R.string.arc28_saved, favorites.size)
        saved.isEnabled = enabled && favorites.isNotEmpty()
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
            fun x(offset: Int) = left + (right - left) * (offset - scale.start) / scale.span
            paint.color = 0xff405060.toInt()
            canvas.drawRoundRect(left, mid - 5 * dp, right, mid + 5 * dp, 4 * dp, 4 * dp, paint)
            paint.color = 0xff50dfcc.toInt()
            for (clip in hour.intervals) {
                val begin = hour.second(clip.from)
                val end = hour.second(clip.to)
                if (end <= scale.start || begin >= scale.start + scale.span) continue
                canvas.drawRect(maxOf(left, x(begin)), mid - 5 * dp, minOf(right, maxOf(x(end), x(begin) + 1)), mid + 5 * dp, paint)
            }
            paint.color = 0xffffbb63.toInt()
            for (marker in markers) {
                if (marker.offset !in scale.start until scale.start + scale.span) continue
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
