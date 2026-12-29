package myicsee.app.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import myicsee.app.R
import myicsee.core.NormalizedBox
import myicsee.core.PersonObservation
import kotlin.math.ceil

private const val SNAPSHOT_CHANNEL = "local_person_v1"
private const val SNAPSHOT_ID = 8381
private const val SNAPSHOT_LIFE_MS = 30_000L

/** No bitmap is created for the notification unless explicitly enabled in this session. */
internal class VisionAlerts(
    private val context: Context,
    private val photo: Boolean,
) : AutoCloseable {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val policy = VisionAlertPolicy()
    private var posted = false
    private var closed = false

    @Synchronized
    fun observe(
        frame: Bitmap,
        observation: PersonObservation,
        captured: Long,
    ) {
        val nm = manager ?: return
        if (closed || !policy.accept(observation.state, captured, SystemClock.elapsedRealtime())) return
        val box = observation.box ?: return
        if (!CameraEventNotifications(context).allowed()) return
        runCatching {
            val title = context.getString(R.string.vision_person)
            nm.createNotificationChannel(
                NotificationChannel(SNAPSHOT_CHANNEL, title, NotificationManager.IMPORTANCE_DEFAULT),
            )
            val note =
                Notification
                    .Builder(context, SNAPSHOT_CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(context.getString(R.string.vision_notification))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setAutoCancel(true)
                    .setTimeoutAfter(SNAPSHOT_LIFE_MS)
            if (photo) note.setStyle(Notification.BigPictureStyle().bigPicture(crop(frame, box)))
            nm.notify(SNAPSHOT_ID, note.build())
            posted = true
        }
    }

    private fun crop(
        frame: Bitmap,
        box: NormalizedBox,
    ): Bitmap {
        val rect =
            Rect(
                (frame.width * box.left).toInt(),
                (frame.height * box.top).toInt(),
                ceil(frame.width * box.right).toInt(),
                ceil(frame.height * box.bottom).toInt(),
            )
        return Bitmap.createBitmap(frame, rect.left, rect.top, rect.width(), rect.height())
    }

    @Synchronized
    override fun close() {
        closed = true
        if (posted) runCatching { manager?.cancel(SNAPSHOT_ID) }
    }
}
