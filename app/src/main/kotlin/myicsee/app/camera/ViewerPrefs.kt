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

private fun storeFor(context: Context) = context.getSharedPreferences("viewer17", Context.MODE_PRIVATE)

internal fun automaticPlayback(context: Context, id: String) = storeFor(context).getBoolean("$id.auto", true)

internal fun lightTiles(context: Context, id: String) = storeFor(context).getBoolean("$id.light", false)

internal fun vpnLightTiles(context: Context, id: String) = storeFor(context).getBoolean("$id.vpnLight", false)

internal fun adaptiveTiles(context: Context, id: String) = storeFor(context).getBoolean("$id.adaptive", false)

internal fun disableLightTiles(context: Context, id: String) {
    storeFor(context).edit().remove("$id.light").remove("$id.vpnLight").remove("$id.adaptive").apply()
}

internal fun lossTag(id: String, lens: Int) = "$id:$lens"

internal class ViewerPrefs(
    private val host: CameraPreviewActivity,
) {
    private val store get() = storeFor(host)

    private fun key(value: String) = host.camera.id + "." + value

    val automatic get() = automaticPlayback(host, host.camera.id)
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
        val light = check(R.string.stream_light_tiles, lightTiles(host, host.camera.id)).apply {
            visible(host.camera.hasOnvif())
        }
        val vpnLight = check(R.string.stream_vpn_light, vpnLightTiles(host, host.camera.id)).apply {
            visible(host.camera.hasOnvif())
        }
        val adaptive = check(R.string.stream28_adaptive, adaptiveTiles(host, host.camera.id)).apply {
            visible(host.camera.hasOnvif())
        }
        if (host.camera.hasOnvif()) {
            box.addView(TextView(host).apply { setText(R.string.stream28_help) })
        }
        val xm =
            check(R.string.retry_xm, allowSecond).apply {
                visible(!host.camera.hasOnvif() && StreamRepair.path(host.camera) == "/1")
            }
        val alert = check(R.string.loss_alert, notices)
        box.addView(TextView(host).apply { setText(R.string.stream28_recovery_help) })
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
                        .putBoolean(key("light"), light.isChecked && host.camera.hasOnvif())
                        .putBoolean(key("vpnLight"), vpnLight.isChecked && host.camera.hasOnvif())
                        .putBoolean(key("adaptive"), adaptive.isChecked && host.camera.hasOnvif())
                        .putBoolean(key("xm"), xm.isChecked)
                        .putBoolean(key("alert"), alert.isChecked)
                        .apply()
                    val notifications = CameraEventNotifications(host)
                    if (alert.isChecked && !notifications.allowed()) notifications.request(host)
                    if (!alert.isChecked) {
                        restored(0)
                        restored(1)
                    }
                }.show()
        return AutoCloseable { dialog.dismiss() }
    }

    fun notifyLoss(lens: Int) = StreamAlerts.lost(host, host.camera.id, lens, host.camera.hasSecondLens())

    fun restored(lens: Int) = StreamAlerts.restored(host, host.camera.id, lens)
}

/** The alert for one lens survives recovery of its sibling. No address or camera name reaches the shade. */
internal object StreamAlerts {
    fun lost(
        context: Context,
        id: String,
        lens: Int,
        dual: Boolean,
    ) {
        if (!storeFor(context).getBoolean("$id.alert", false) || !CameraEventNotifications(context).allowed()) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannel(
                NotificationChannel(
                    NOTICE_CHANNEL,
                    context.getString(R.string.loss_channel),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ),
            )
            val title = if (dual) {
                context.getString(R.string.stream_loss_lens, lens + 1)
            } else {
                context.getString(R.string.loss_channel)
            }
            val alert =
                Notification
                    .Builder(context, NOTICE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_camera)
                    .setContentTitle(title)
                    .setContentText(context.getString(R.string.loss_text))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setTimeoutAfter(EXPIRY_MS)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .build()
            nm.notify(lossTag(id, lens), NOTICE_ID, alert)
        }
    }

    fun restored(
        context: Context,
        id: String,
        lens: Int,
    ) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(lossTag(id, lens), NOTICE_ID)
        }
    }
}
