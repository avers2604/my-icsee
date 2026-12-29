package myicsee.app.camera

import android.app.AlertDialog
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R

internal class ReplayControl(private val host: CameraPreviewActivity) {
    private var exporting = false
    fun label(button: Button, replay: EncodedReplay?) {
        val duration = replay?.seconds ?: 0
        button.isSelected = duration > 0
        button.text = if (duration > 0) host.getString(R.string.replay_on, duration) else host.getString(R.string.replay_title)
    }

    fun dialog(stream: LiveCameraStream, button: Button): AutoCloseable {
        val replay = checkNotNull(stream.replay)
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            val pad = LiveLayout.dp(host, 18)
            setPadding(pad, pad, pad, pad)
        }
        val state = TextView(host)
        box.addView(state)
        box.addView(TextView(host).apply { setText(R.string.replay_note) })
        val audio = CheckBox(host).apply {
            isChecked = replay.withAudio
            setText(R.string.replay_sound)
        }
        box.addView(audio)
        val dialog = AlertDialog.Builder(host).setTitle(R.string.replay_title)
            .setView(ScrollView(host).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null).create()
        fun action(title: String, onClick: () -> Unit) = Button(host).also {
            it.setAllCaps(false)
            it.text = title
            it.setOnClickListener { if (host.interactive && stream.replay === replay) onClick() }
            box.addView(it)
        }
        val save = action(host.getString(R.string.replay_export)) {
            val clip = replay.snapshot(includeAudio = audio.isChecked)
            if (clip == null || exporting) {
                host.message(R.string.replay_wait)
            } else {
                exporting = true
                dialog.dismiss()
                val app = host.applicationContext
                host.lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) { runCatching { LiveCaptureStore(app).replay(clip) } }
                    exporting = false
                    host.message(when {
                        result.isFailure -> R.string.capture_video_failed
                        clip.hasAudio -> R.string.replay_saved_audio
                        else -> R.string.replay_saved
                    })
                }
            }
        }
        for (seconds in listOf(10, 30, 0)) {
            val text = if (seconds == 0) host.getString(R.string.replay_off) else host.getString(R.string.replay_start, seconds)
            action(text) {
                replay.enable(seconds, seconds > 0 && audio.isChecked)
                label(button, replay)
                dialog.dismiss()
            }
        }
        val timer = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || stream.replay !== replay) return
                val elapsed = replay.duration()
                state.text = host.getString(R.string.replay_time, elapsed)
                save.isEnabled = !exporting && elapsed > 0
                state.postDelayed(this, 500)
            }
        }
        dialog.setOnDismissListener { state.removeCallbacks(timer) }
        dialog.show()
        timer.run()
        return AutoCloseable { dialog.dismiss() }
    }
}
