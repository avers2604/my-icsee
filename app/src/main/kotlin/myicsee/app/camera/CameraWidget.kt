package myicsee.app.camera

import android.app.AlertDialog
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.CheckBox
import android.widget.RemoteViews
import android.widget.Toast
import myicsee.app.MainActivity
import myicsee.app.R
import java.text.DateFormat
import java.util.Date

/** A single deliberately shared still for all home widgets. Never open a network request from a widget. */
class CameraWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        clear(context)
    }

    override fun onDisabled(context: Context) {
        consent.revoke()
        context.getSharedPreferences(STORE, 0).edit().clear().apply()
    }

    companion object {
        private val consent = WidgetConsent()
        private const val STORE = "widget20"
        private fun manager(context: Context) = AppWidgetManager.getInstance(context)
        private fun ids(context: Context) = manager(context).getAppWidgetIds(ComponentName(context, CameraWidget::class.java))

        private fun update(context: Context, target: Intent, bitmap: Bitmap?, text: String) {
            val view = RemoteViews(context.packageName, R.layout.camera_widget_view)
            if (bitmap != null) view.setImageViewBitmap(R.id.widget_photo, bitmap)
            else view.setImageViewResource(R.id.widget_photo, R.drawable.ic_camera)
            view.setTextViewText(R.id.widget_time, text)
            view.setOnClickPendingIntent(
                R.id.widget_area, PendingIntent.getActivity(
                    context, 2081, target, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            manager(context).updateAppWidget(ids(context), view)
        }

        internal fun clear(context: Context, cameraId: String? = null) {
            val prefs = context.getSharedPreferences(STORE, 0)
            if (cameraId != null && prefs.getString("owner", null) != cameraId) return
            consent.revoke()
            prefs.edit().clear().apply()
            runCatching { update(context, Intent(context, MainActivity::class.java), null, context.getString(R.string.widget_empty)) }
        }
    }

    /** User permission lasts only for the current decoder, lens and crop. */
    internal class Stream(
        private val host: CameraPreviewActivity,
        private val active: () -> LiveCameraStream,
        private val target: () -> CameraVideoFrame,
    ) {
        private val main = Handler(Looper.getMainLooper())
        private var grant: Any? = null

        fun stop() {
            grant?.let { consent.release(it) }
            grant = null
            main.removeCallbacksAndMessages(null)
        }

        fun show(): AutoCloseable {
            val owner = host.camera
            val stream = active()
            val frame = target()
            val region = frame.region
            val clock = stream.videoClock
            val choice = CheckBox(host).apply {
                isSaveEnabled = false
                setText(R.string.widget29_auto)
                isChecked = grant?.let { consent.holds(it) } == true
            }
            val dialog = AlertDialog.Builder(host)
                .setTitle(R.string.widget_label)
                .setMessage(R.string.widget_permission)
                .setView(choice)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.widget_clear) { _, _ -> stop(); clear(host) }
                .setPositiveButton(R.string.widget_set) { _, _ ->
                    stop()
                    if (!runCatching { ids(host).isNotEmpty() }.getOrDefault(false)) {
                        notice(R.string.widget_install)
                    } else {
                        val ticket = consent.issue()
                        grant = ticket
                        val periodic = choice.isChecked
                        fun current() = grant === ticket && consent.holds(ticket) && host.interactive &&
                            host.camera === owner && active() === stream && target() === frame && frame.region == region &&
                            stream.videoClock === clock && stream.ready && frame.isShown
                        fun fail(first: Boolean) {
                            stop()
                            notice(if (first) R.string.capture_unavailable else R.string.widget29_failed)
                        }
                        val started = SystemClock.elapsedRealtime()
                        fun publish(first: Boolean) {
                            if (!current()) {
                                if (grant === ticket) stop()
                                return
                            }
                            if (!host.hasWindowFocus()) {
                                when {
                                    !first -> main.postDelayed({ publish(false) }, REFRESH_MS)
                                    SystemClock.elapsedRealtime() - started < 1_500L -> main.postDelayed({ publish(true) }, 125L)
                                    else -> fail(true)
                                }
                                return
                            }
                            val captured = clock.get()
                            if (!WidgetConsent.fresh(captured, SystemClock.elapsedRealtime())) return fail(first)
                            val source = LiveCapturePixels.create(frame, false) ?: return fail(first)
                            source.copy(Handler(Looper.getMainLooper())) { bitmap ->
                                if (!current()) {
                                    if (grant === ticket) stop()
                                    return@copy
                                }
                                if (!host.hasWindowFocus() || bitmap == null ||
                                    !WidgetConsent.fresh(captured, SystemClock.elapsedRealtime())
                                ) return@copy fail(first)
                                val shown = runCatching {
                                    check(ids(host).isNotEmpty())
                                    val scale = 360f / maxOf(bitmap.width, bitmap.height)
                                    val small = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                                        (bitmap.height * scale).toInt().coerceAtLeast(1), true)
                                    val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date())
                                    val link = Intent(host, CameraPreviewActivity::class.java)
                                        .putExtra(CameraPreviewActivity.EXTRA_ID, owner.id)
                                        .putExtra(CameraPreviewActivity.EXTRA_LENS, stream.index)
                                    host.getSharedPreferences(STORE, 0).edit().putString("owner", owner.id).apply()
                                    update(host, link, small, host.getString(R.string.widget_time, stamp))
                                }
                                if (shown.isFailure) return@copy fail(first)
                                if (first) notice(if (periodic) R.string.widget29_active else R.string.widget_done)
                                if (periodic) main.postDelayed({ publish(false) }, REFRESH_MS) else stop()
                            }
                        }
                        // Let the confirmation dialog release focus before taking the first snapshot.
                        main.postDelayed({ publish(true) }, 250L)
                    }
                }.show()
            return AutoCloseable { dialog.dismiss() }
        }

        private fun notice(id: Int) = Toast.makeText(host, id, Toast.LENGTH_SHORT).show()

        private companion object {
            const val REFRESH_MS = 15_000L
        }
    }
}

/** One grant for all widgets. Revocation also invalidates in-flight copies. */
internal class WidgetConsent {
    private var active: Any? = null
    @Synchronized fun issue(): Any = Any().also { active = it }
    @Synchronized fun revoke() { active = null }
    @Synchronized fun holds(value: Any) = active === value
    @Synchronized fun release(value: Any) { if (holds(value)) revoke() }

    companion object {
        fun fresh(captured: Long, now: Long) = captured >= 0 && now - captured in 0L..1_500L
    }
}
