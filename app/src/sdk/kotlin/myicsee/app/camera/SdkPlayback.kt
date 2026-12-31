package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import myicsee.app.R
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Half-open SD interval, in the camera's own clock. Never seek into the next file or channel. */
internal class SdkPlayback(private val range: SdkMediaRange) {
    val lastSecond = (Duration.between(range.from, range.to).seconds - 1).coerceIn(0L, 86399L).toInt()

    fun target(offset: Int): LocalDateTime? {
        if (offset !in 0..lastSecond || range.from.nano != 0) return null
        return range.from.plusSeconds(offset.toLong()).takeIf { it < range.to }
    }

    /** DevRecordManager.seekToTime takes seconds since midnight and midnight in the SDK time base. */
    fun arguments(offset: Int, sdkTime: (IntArray) -> Int): Pair<Int, Int>? {
        val time = target(offset) ?: return null
        if (time.year !in 1970..9999) return null
        val midnight = sdkTime(intArrayOf(time.year, time.monthValue, time.dayOfMonth, 0, 0, 0))
        val seconds = time.toLocalTime().toSecondOfDay()
        if (midnight <= 0 || midnight > Int.MAX_VALUE - seconds) return null
        return seconds to (midnight + seconds)
    }

    /** A position picker only. Do not simulate progress when the camera sends no clock. */
    fun picker(host: Activity, selected: Int, seek: (Int) -> Unit): AlertDialog {
        val space = LiveLayout.dp(host, 16)
        val column = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(space, space, space, 0)
        }
        val display = TextView(host).apply {
            textSize = 23f
            gravity = Gravity.CENTER
        }
        val slider = SeekBar(host).apply {
            max = lastSecond
            progress = selected.coerceIn(0, lastSecond)
            minimumHeight = LiveLayout.dp(host, 48)
            contentDescription = host.getString(R.string.sdk25_position)
            setKeyProgressIncrement(1)
        }
        val clock = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)
        fun update() {
            display.text = target(slider.progress)?.format(clock)
            slider.stateDescription = display.text
        }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(view: SeekBar, value: Int, byUser: Boolean) = update()
            override fun onStartTrackingTouch(view: SeekBar) = Unit
            override fun onStopTrackingTouch(view: SeekBar) = Unit
        })
        update()
        column.addView(display)
        column.addView(slider)
        column.addView(TextView(host).apply { text = range.label(); gravity = Gravity.CENTER })
        return AlertDialog.Builder(host)
            .setTitle(R.string.sdk25_position).setView(column)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.sdk25_jump) { _, _ -> seek(slider.progress) }
            .show()
    }

    companion object {
        val speeds = -2..2
        fun canMove(ready: Boolean, paused: Boolean, busy: Boolean, archive: Boolean) =
            ready && !paused && !busy && archive
    }
}
