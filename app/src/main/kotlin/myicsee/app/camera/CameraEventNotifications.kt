package myicsee.app.camera

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import myicsee.app.R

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

    fun post(): Boolean {
        if (!allowed()) return false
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
                    .setContentText(context.getString(R.string.events_notification_generic))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setOnlyAlertOnce(false)
                    .setAutoCancel(true)
                    .setTimeoutAfter(ALERT_LIFETIME_MS)
                    .build()
            nm.notify(ALERT_ID, notification)
            true
        }.getOrDefault(false)
    }
}
