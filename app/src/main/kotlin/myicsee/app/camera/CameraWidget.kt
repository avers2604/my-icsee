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
        context.getSharedPreferences(STORE, 0).edit().clear().apply()
    }

    companion object {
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
            prefs.edit().clear().apply()
            runCatching { update(context, Intent(context, MainActivity::class.java), null, context.getString(R.string.widget_empty)) }
        }

        internal fun show(host: CameraPreviewActivity, active: LiveCameraStream, frame: CameraVideoFrame): AutoCloseable {
            val owner = host.camera
            val lens = active.index
            val dialog = AlertDialog.Builder(host)
                .setTitle(R.string.widget_label)
                .setMessage(R.string.widget_permission)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.widget_clear) { _, _ -> clear(host) }
                .setPositiveButton(R.string.widget_set) { _, _ ->
                    fun notice(id: Int) = Toast.makeText(host, id, Toast.LENGTH_LONG).show()
                    val source = LiveCapturePixels.create(frame, false)
                    if (runCatching { ids(host).isNotEmpty() }.getOrDefault(false).not()) {
                        notice(R.string.widget_install)
                    } else if (source == null || !active.ready) {
                        notice(R.string.capture_unavailable)
                    } else {
                        source.copy(Handler(Looper.getMainLooper())) { bitmap ->
                            if (!host.interactive || host.camera !== owner || !active.ready) return@copy
                            if (bitmap == null) return@copy notice(R.string.capture_unavailable)
                            val scale = 360f / maxOf(bitmap.width, bitmap.height)
                            val small = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1),
                                (bitmap.height * scale).toInt().coerceAtLeast(1), true)
                            val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date())
                            val target = Intent(host, CameraPreviewActivity::class.java)
                                .putExtra(CameraPreviewActivity.EXTRA_ID, owner.id)
                                .putExtra(CameraPreviewActivity.EXTRA_LENS, lens)
                            val result = runCatching {
                                host.getSharedPreferences(STORE, 0).edit().putString("owner", owner.id).apply()
                                update(host, target, small, host.getString(R.string.widget_time, stamp))
                            }
                            notice(if (result.isSuccess) R.string.widget_done else R.string.capture_unavailable)
                        }
                    }
                }.show()
            return AutoCloseable { dialog.dismiss() }
        }
    }
}
