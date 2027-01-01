package myicsee.app.camera

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import myicsee.app.R

/** Relative ticks on one phone. Never compare the camera's civil time with the phone's clock. */
internal object OpticalDelay {
    fun estimate(shown: String, requestedMs: Long, doneMs: Long): Long? {
        if (shown.length !in 1..3 || shown.any { it !in '0'..'9' }) return null
        val read = shown.toLong() * 10L
        if (requestedMs !in 4000..8500L || doneMs - requestedMs !in 0..120L || read < 10L) return null
        return (requestedMs + (doneMs - requestedMs) / 2 - read).takeIf { it in 10L..8000L }
    }

    // Only numeric metrics and enum-like labels. No exception text, URLs, names, device or connection IDs.
    fun report(api: Int, sdk: Boolean, ready: Boolean, pair: Boolean, stats: LivePlaybackReport?, delay: Long?): String =
        buildString {
            appendLine("My iCSee 0.2.0-beta.30")
            appendLine("Android API=$api SDK=$sdk RTSP=$ready dual=$pair")
            stats?.let {
                val dec = it.decoder
                val codec = when (dec?.mime) {
                    "video/hevc" -> "H265"
                    "video/avc" -> "H264"
                    else -> "?"
                }
                appendLine("codec=$codec hardware=${dec?.hardware ?: "?"} low_latency_request=${dec?.lowLatencyRequested ?: "?"}")
                appendLine("first_frame_ms=${it.firstFrameMs ?: "?"} buffer_ms=${it.bufferedMs} stalls=${it.stalls}")
                appendLine("duration_s=${it.durationSeconds} handoff=${it.continued} ended=${it.finished}")
            }
            if (delay != null) appendLine("optical_estimate_ms=$delay")
        }.trimEnd()
}

internal class OpticalTest(
    private val host: CameraPreviewActivity,
    private val stream: LiveCameraStream,
    private val frame: CameraVideoFrame,
    private val measured: (Long) -> Unit,
) : AutoCloseable {
    private val session = stream.videoClock
    private val main = Handler(Looper.getMainLooper())
    private var dialog: AlertDialog? = null
    private var serial = 0
    private val panel = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val p = LiveLayout.dp(host, 16)
        setPadding(p, p, p, p)
    }
    private fun current(token: Int) = serial == token && dialog?.isShowing == true && host.interactive &&
        stream.ready && session === stream.videoClock && SystemClock.elapsedRealtime() - session.get() in 0..800L
    private fun label(id: Int) = TextView(host).apply { setText(id); panel.addView(this) }
    private fun action(id: Int, run: () -> Unit) = Button(host).apply {
        setText(id)
        setOnClickListener { run() }
        panel.addView(this)
    }
    fun show() {
        dialog = AlertDialog.Builder(host).setTitle(R.string.lag29_title)
            .setView(ScrollView(host).apply { addView(panel) })
            .setNegativeButton(android.R.string.cancel, null).setOnDismissListener { retire() }.show()
        label(R.string.lag29_aim)
        action(R.string.lag29_start) { start() }
    }
    private fun failure() {
        panel.removeAllViews()
        label(R.string.lag29_retry)
        action(R.string.lag29_start) { start() }
    }
    private fun start() {
        val token = ++serial
        panel.removeAllViews()
        val clock = TextView(host).apply {
            text = "000"
            setTextColor(Color.BLACK)
            setBackgroundColor(Color.WHITE)
            textSize = 82f
            setSingleLine()
            setAutoSizeTextTypeUniformWithConfiguration(28, 100, 2, android.util.TypedValue.COMPLEX_UNIT_SP)
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            panel.addView(this, -1, LiveLayout.dp(host, 156))
        }
        label(R.string.lag29_wait)
        val source = LiveCapturePixels.create(frame, false) ?: return failure()
        val start = SystemClock.elapsedRealtime()
        fun tick() {
            if (serial != token) return
            if (!current(token)) return failure()
            val elapsed = SystemClock.elapsedRealtime() - start
            if (elapsed < 6000L) {
                clock.text = (elapsed / 10).toString().padStart(3, '0')
                clock.postOnAnimation { tick() }
                return
            }
            source.copy(main) { bitmap ->
                if (token != serial) return@copy
                val done = SystemClock.elapsedRealtime() - start
                if (bitmap == null || !current(token) || done - elapsed > 120 || elapsed > 8500) return@copy failure()
                panel.removeAllViews()
                panel.addView(ImageView(host).apply {
                    adjustViewBounds = true
                    setImageBitmap(bitmap)
                }, -1, -2)
                val entry = EditText(host).apply {
                    hint = host.getString(R.string.lag29_digits)
                    inputType = InputType.TYPE_CLASS_NUMBER
                    filters = arrayOf(android.text.InputFilter.LengthFilter(3))
                    isSaveEnabled = false
                    importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                    panel.addView(this)
                }
                action(R.string.lag29_read) {
                    val ms = OpticalDelay.estimate(entry.text.toString(), elapsed, done)
                    if (ms == null) entry.error = host.getString(R.string.lag29_invalid)
                    else if (stream.videoClock === session && host.interactive) {
                        measured(ms)
                        close()
                    } else failure()
                }
                action(R.string.lag29_start) { start() }
            }
        }
        clock.postOnAnimation { tick() }
    }
    private fun retire() {
        serial++
        panel.removeAllViews()
        dialog = null
    }
    override fun close() {
        dialog?.dismiss()
        retire()
    }
}

internal fun previewReport(host: CameraPreviewActivity, report: String): AlertDialog =
    AlertDialog.Builder(host).setTitle(R.string.lag29_export).setMessage(report)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.lag29_share) { _, _ ->
            val action = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
            runCatching { host.startActivity(Intent.createChooser(action, host.getString(R.string.lag29_export))) }
                .onFailure { Toast.makeText(host, R.string.lag29_noshare, Toast.LENGTH_SHORT).show() }
        }.show()
