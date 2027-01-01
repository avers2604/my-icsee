package myicsee.app.camera

import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R

/** Ephemeral evidence of completed, user-initiated XM transactions. Never store addresses or secrets. */
internal object XmEvidence {
    private data class Result(val status: Int, val at: Long)
    private val cache = LinkedHashMap<Pair<String, String>, Result>()
    @Synchronized fun note(id: String, kind: String, status: Int) {
        cache[id to kind] = Result(status, SystemClock.elapsedRealtime())
        if (cache.size > 200) cache.remove(cache.keys.first())
    }
    @Synchronized fun get(id: String, kind: String): Int {
        val result = cache[id to kind] ?: return R.string.cap_unknown
        return if (SystemClock.elapsedRealtime() - result.at in 0..300_000L) result.status else R.string.cap_unknown
    }
    @Synchronized fun forget(id: String) {
        cache.keys.removeAll { it.first == id }
    }
}

/** No probing on entry. Each link reuses the ordinary control and its existing permission checks. */
internal class CapabilitySheet(
    private val host: CameraPreviewActivity, private val ui: LivePreviewUi, private val stream: LiveCameraStream,
    private val frame: CameraVideoFrame = ui.first,
) : AutoCloseable {
    private val camera = host.camera
    private var dialog: AlertDialog? = null
    private var optical: OpticalTest? = null
    private var preview: AlertDialog? = null
    private var history: AlertDialog? = null
    private var lag: Long? = null
    private val initialStream = stream.videoClock

    fun show() {
        val pad = LiveLayout.dp(host, 16)
        val box = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        fun info(value: String) = TextView(host).apply {
            text = value
            setPadding(0, pad / 3, 0, pad / 3)
            box.addView(this)
        }
        fun text(id: Int) = host.getString(id)
        fun button(value: String, enabled: Boolean, click: (Button) -> Unit) {
            box.addView(Button(host).apply {
                setAllCaps(false)
                text = value
                isEnabled = enabled
                setOnClickListener { if (host.interactive && host.camera === camera) click(this) }
            })
        }
        val route = runCatching {
            CameraLan.endpoint(host, checkNotNull(ConnectLan.parsePrivateV4(camera.host())), camera.id)
        }.getOrNull()
        info(text(when {
            route == null -> R.string.cap_down
            route.remote -> R.string.cap_vpn
            else -> R.string.cap_local
        }))
        val failure = stream.lastFailure
        if (!stream.ready && failure != null) info("RTSP · " + text(failure))
        else info(text(if (stream.ready) R.string.cap_ready else R.string.cap_idle))
        info(text(when {
            camera.hasSecondLens() -> R.string.cap_pair
            ui.first.region.split -> R.string.cap_crop
            else -> R.string.cap_single
        }))
        val delay = info(text(R.string.lag29_none))
        button(text(R.string.lag29_title), stream.ready) {
            optical?.close()
            optical = OpticalTest(host, stream, frame) {
                lag = it
                delay.text = host.getString(R.string.lag29_estimate, it)
            }.also { it.show() }
        }
        button(text(R.string.lag29_export), true) {
            preview?.dismiss()
            preview = previewReport(host, OpticalDelay.report(android.os.Build.VERSION.SDK_INT, SdkEntry.enabled,
                stream.ready, camera.hasSecondLens(), stream.diagnostics(false), lag.takeIf { initialStream === stream.videoClock }))
        }
        val result = info("")
        result.visible(false)
        button(text(R.string.cap_test), route != null) { test ->
            result.visible(true)
            result.setText(R.string.cap_wait)
            test.isEnabled = false
            host.lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    CameraReachability.network(host, camera) == route?.network && CameraReachability.test(host, camera)
                }
                if (dialog?.isShowing == true && host.camera === camera) {
                    result.setText(if (ok) R.string.cap_ok else R.string.cap_fail)
                    test.isEnabled = true
                }
            }
        }
        info(CameraVault.controlAccess(host, camera).description(host, camera))
        info(text(R.string.access23_help))
        DvripFeedback.status(host, camera.host())?.let(::info)
        if (CameraObservationService.blocksArchive(camera.id, camera.host())) info(text(R.string.cap_obs))
        if (SdkEntry.enabled && !CloudProvider.AVAILABLE) {
            info(SdkEntry.summary(host, camera))
            button(text(R.string.camera26_configure), ui.configuration.isEnabled) {
                close()
                ui.configuration.performClick()
            }
        }
        val records = CapabilityHistory.read(host, camera)
        button(host.getString(R.string.history29_title, records.size), true) { trigger ->
            val found = CapabilityHistory.read(host, camera)
            val content = buildString {
                append(text(R.string.history29_note))
                if (found.isEmpty()) append("\n\n").append(text(R.string.history29_empty))
                found.forEach { append("\n\n").append(it.describe(host)) }
            }
            history?.dismiss()
            val builder = AlertDialog.Builder(host)
                .setTitle(host.getString(R.string.history29_title, found.size))
                .setMessage(content)
                .setNegativeButton(android.R.string.cancel, null)
            if (found.isNotEmpty()) builder.setNeutralButton(R.string.history29_clear) { _, _ ->
                if (host.interactive && host.camera === camera) {
                    CapabilityHistory.clear(host, camera.id)
                    trigger.text = host.getString(R.string.history29_title, 0)
                }
            }
            history = builder.show()
        }
        info(text(R.string.cap_status))
        fun row(label: Int, kind: String, target: Button) {
            val state = text(XmEvidence.get(camera.id, kind))
            button(text(label) + " · XM · " + state, target.isEnabled && target.visibility == android.view.View.VISIBLE) {
                close()
                if (target.isEnabled) target.performClick()
            }
        }
        if (camera.hasOnvif()) {
            button(text(R.string.player_ptz), ui.control.isEnabled) { close(); ui.control.performClick() }
        } else row(R.string.player_ptz, "TURN", ui.control)
        info(text(R.string.quick_talk) + " · XM · " + text(XmEvidence.get(camera.id, "VOICE")))
        row(R.string.quick_light, "LIGHT", ui.light)
        row(R.string.player_ai, "TRACKING", ui.ai)
        row(R.string.player_archive, "ARCHIVE", ui.archive)
        row(R.string.my_events, "EVENTS", ui.events)
        row(R.string.player_settings, "CONTROL", ui.settings)
        val notifications = host.getSystemService(NotificationManager::class.java)
        for ((key, title) in listOf(
            "live_availability" to R.string.loss_channel,
            "camera_events_v1" to R.string.events_title,
            "camera_observation_v1" to R.string.events_bg_channel,
        )) {
            val channel = notifications?.getNotificationChannel(key)
            val allowed = CameraEventNotifications(host).allowed() && channel?.importance != NotificationManager.IMPORTANCE_NONE
            button(text(title) + " · " + text(if (allowed) R.string.cap_allowed else R.string.cap_blocked), true) {
                val intent = if (channel != null) Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_CHANNEL_ID, key) else Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                intent.putExtra(Settings.EXTRA_APP_PACKAGE, host.packageName)
                runCatching { host.startActivity(intent) }
            }
        }
        dialog = AlertDialog.Builder(host).setTitle(R.string.cap_title)
            .setView(ScrollView(host).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    override fun close() {
        history?.dismiss()
        optical?.close()
        preview?.dismiss()
        dialog?.dismiss()
        dialog = null
    }
}
