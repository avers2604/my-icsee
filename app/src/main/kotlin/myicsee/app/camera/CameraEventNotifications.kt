package myicsee.app.camera

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import myicsee.app.R
import myicsee.core.AlarmEvent
import myicsee.core.ObservationPolicy

private const val SNOOZE = "myicsee.events.SNOOZE"
private const val MUTES = "camera_notification_mutes"
private const val ALERT_ID = 8201
private const val ALERT_LIFETIME_MS = 60000L
private const val NOTIFICATION_API = 33
private const val PERMISSION_REQUEST = 82

/** Notifications are generic; camera names and detection details stay in the local journal. */
internal class CameraEventNotifications(
    private val context: Context,
) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun allowed(): Boolean =
        manager?.areNotificationsEnabled() == true &&
            (
                Build.VERSION.SDK_INT < NOTIFICATION_API ||
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            )

    fun request(activity: Activity) {
        if (Build.VERSION.SDK_INT >= NOTIFICATION_API &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), PERMISSION_REQUEST)
        } else {
            activity.startActivity(
                android.content
                    .Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.packageName),
            )
        }
    }

    private val mutes get() = context.getSharedPreferences(MUTES, Context.MODE_PRIVATE)

    fun muted(id: String): Boolean =
        ObservationPolicy.muted(mutes.getLong(id, 0), System.currentTimeMillis())

    fun silence(
        id: String,
        mute: Boolean,
    ) {
        if (!ObservationPolicy.validCamera(id)) return
        if (mute) {
            mutes.edit().putLong(id, System.currentTimeMillis() + ObservationPolicy.MUTE_MILLIS).apply()
            manager?.cancel(id, ALERT_ID)
        } else {
            mutes.edit().remove(id).apply()
        }
    }

    fun post(
        id: String,
        event: AlarmEvent,
    ): Boolean {
        if (!allowed() || !ObservationPolicy.validCamera(id) || muted(id)) return false
        val open = EventArchiveLink.intent(context, id, event)?.setIdentifier(id) ?: return false
        val tap = PendingIntent.getActivity(
            context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val intent = Intent(context, CameraAlertSnoozeReceiver::class.java).setIdentifier(id).setAction(SNOOZE)
        val quiet = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val nm = manager ?: return false
        return runCatching {
            nm.createNotificationChannel(
                NotificationChannel(
                    "camera_events_v1",
                    context.getString(R.string.events_title),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            if (nm.getNotificationChannel("camera_events_v1")?.importance ==
                NotificationManager.IMPORTANCE_NONE
            ) {
                return false
            }
            val notification =
                Notification
                    .Builder(context, "camera_events_v1")
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(context.getString(R.string.events_title))
                    .setContentText(context.getString(R.string.events20_new))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setContentIntent(tap)
                    .addAction(Notification.Action.Builder(null, context.getString(R.string.events20_mute), quiet).build())
                    .setOnlyAlertOnce(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(ALERT_LIFETIME_MS)
                    .build()
            nm.notify(id, ALERT_ID, notification)
            true
        }.getOrDefault(false)
    }
}

/** Private manifest receiver, scoped to the camera for which the notification was posted. */
internal class CameraAlertSnoozeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != SNOOZE) return
        val id = intent.identifier ?: return
        CameraEventNotifications(context).silence(id, true)
    }
}
