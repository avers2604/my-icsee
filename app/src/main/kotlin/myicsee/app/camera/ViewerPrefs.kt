package myicsee.app.camera

import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import myicsee.app.R

private const val NOTICE_ID = 17230
private const val NOTICE_CHANNEL = "live_availability"
private const val EXPIRY_MS = 120000L

internal class ViewerPrefs(
    private val host: CameraPreviewActivity,
) {
    private val store get() = host.getSharedPreferences("viewer17", Context.MODE_PRIVATE)

    private fun key(value: String) = host.camera.id + "." + value

    val automatic get() = store.getBoolean(key("auto"), true)
    val remember get() = store.getBoolean(key("save"), true)
    val allowSecond get() = store.getBoolean(key("xm"), false)
    private val notices get() = store.getBoolean(key("alert"), false)

    fun dialog(): AutoCloseable {
        val box =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                val gap = LiveLayout.dp(host, StreamRepair.FORM_PADDING)
                setPadding(gap, 0, gap, 0)
            }

        fun check(
            label: Int,
            checked: Boolean,
        ) = CheckBox(host).apply {
            setText(label)
            isChecked = checked
            box.addView(this)
        }
        val auto = check(R.string.retry_enable, automatic)
        val save = check(R.string.retry_remember, remember)
        val xm =
            check(R.string.retry_xm, allowSecond).apply {
                visible(!host.camera.hasOnvif() && StreamRepair.path(host.camera) == "/1")
            }
        val alert = check(R.string.loss_alert, notices)
        box.addView(TextView(host).apply { setText(R.string.auto_help) })
        val dialog =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.view_options)
                .setView(ScrollView(host).apply { addView(box) })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    store
                        .edit()
                        .putBoolean(key("auto"), auto.isChecked)
                        .putBoolean(key("save"), save.isChecked)
                        .putBoolean(key("xm"), xm.isChecked)
                        .putBoolean(key("alert"), alert.isChecked)
                        .apply()
                    val notifications = CameraEventNotifications(host)
                    if (alert.isChecked && !notifications.allowed()) notifications.request(host)
                }.show()
        return AutoCloseable { dialog.dismiss() }
    }

    fun notifyLoss() {
        if (!notices || !CameraEventNotifications(host).allowed()) return
        val nm = host.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannel(
                NotificationChannel(
                    NOTICE_CHANNEL,
                    host.getString(R.string.loss_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val alert =
                Notification
                    .Builder(host, NOTICE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_camera)
                    .setContentTitle(host.getString(R.string.loss_channel))
                    .setContentText(host.getString(R.string.loss_text))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setTimeoutAfter(EXPIRY_MS)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .build()
            nm.notify(host.camera.id, NOTICE_ID, alert)
        }
    }

    fun restored() {
        if (notices) host.getSystemService(NotificationManager::class.java)?.cancel(host.camera.id, NOTICE_ID)
    }
}
