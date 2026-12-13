package myicsee.app.camera

import android.Manifest
import android.app.Activity
import android.content.Context
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import myicsee.app.R

/** Notifications are generic; camera names and detection details stay in the local journal. */
internal class CameraEventNotifications(private val context:Context){
    private val manager=context.getSystemService(NotificationManager::class.java)
    fun allowed():Boolean = manager?.areNotificationsEnabled()==true &&
        (Build.VERSION.SDK_INT<33||context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
    fun request(activity:Activity){
        if(Build.VERSION.SDK_INT>=33&&activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),82)
        }else{
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,activity.packageName))
        }
    }
    fun post():Boolean{
        if(!allowed())return false
        val nm=manager?:return false
        return runCatching{
            nm.createNotificationChannel(NotificationChannel("camera_events_v1",context.getString(R.string.events_title),NotificationManager.IMPORTANCE_DEFAULT))
            if(nm.getNotificationChannel("camera_events_v1")?.importance==NotificationManager.IMPORTANCE_NONE)return false
            val notification=Notification.Builder(context,"camera_events_v1")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(context.getString(R.string.events_title))
                .setContentText(context.getString(R.string.events_notification_generic))
                .setVisibility(Notification.VISIBILITY_SECRET).setOnlyAlertOnce(false).setAutoCancel(true)
                .setTimeoutAfter(60000L).build()
            nm.notify(8201,notification);true
        }.getOrDefault(false)
    }
}
