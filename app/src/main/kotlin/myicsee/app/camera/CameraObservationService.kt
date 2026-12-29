package myicsee.app.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import myicsee.app.R
import myicsee.core.AlarmJournal
import myicsee.core.AlarmPolicy
import myicsee.core.CameraAlertFilter
import myicsee.core.ObservationAdmission
import myicsee.core.ObservationPolicy
import java.io.IOException
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean

private const val RESULT_LIFETIME_MS = 60000L

/** One foreground notification, one explicit worker per camera. No automatic reconnect or restart. */
internal class CameraObservationService : Service() {
    private class Session(
        val id: String,
        val policy: AlarmPolicy,
        val duration: Int,
        val lease: ObservationAdmission.Lease,
    ) {
        val cancelled = AtomicBoolean(false)
        var endAt: Long? = null

        @Volatile var client: DvripLightingClient? = null

        fun cancel() {
            cancelled.set(true)
            runCatching { client?.close() }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    // Only the main thread touches this map. Stale notification actions cannot stop a later session.
    private val sessions = linkedMapOf<String, Session>()
    private var foreground = false
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        lastStart = startId
        when (intent?.action) {
            STOP -> sessions[intent.identifier]?.cancel()
            START -> startObservation(intent)
        }
        if (sessions.isEmpty()) stopIdle()
        return START_NOT_STICKY
    }

    private fun startObservation(intent: Intent) {
        val id = intent.getStringExtra(ID) ?: return
        val profile = intent.getStringExtra(PROFILE) ?: return
        val duration = intent.getIntExtra(DURATION, ObservationPolicy.DURATION_SECONDS)
        if (!ObservationPolicy.validProfile(profile) || duration !in ObservationPolicy.durations || !canStart(this)) return
        val lease = ObservationAdmission.shared.tryObserve(id) ?: return
        val run = Session(id, AlarmPolicy.valueOf(profile), duration, lease)
        sessions[lease.token] = run
        try {
            startForeground(STATUS_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            foreground = true
            publishSessions()
            Thread({ observe(run) }, "MyICSee-background-events-" + lease.slot).start()
        } catch (_: RuntimeException) {
            sessions.remove(lease.token)
            lease.close()
            publishSessions()
            refreshNotification()
        }
    }

    private fun notification(): Notification {
        val builder =
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(getString(R.string.events_title))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_SECRET)
        val lines = sessions.values.sortedBy { it.lease.slot }.map { run ->
            val lease = run.lease
            val pending = PendingIntent.getService(this, 0, stopIntent(this, lease.token), PendingIntent.FLAG_IMMUTABLE)
            val label = getString(R.string.events20_stop_slot, lease.slot)
            builder.addAction(Notification.Action.Builder(null, label, pending).build())
            val end = run.endAt
            if (end == null) {
                getString(R.string.events20_connecting, lease.slot, run.duration)
            } else {
                val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.MEDIUM).format(Date(end))
                getString(R.string.events20_session, lease.slot) + " · " + getString(R.string.events20_expires, time)
            }
        }
        return builder
            .setContentText(lines.joinToString(" · "))
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .build()
    }

    private fun refreshNotification() {
        if (foreground && sessions.isNotEmpty()) {
            runCatching { getSystemService(NotificationManager::class.java)?.notify(STATUS_ID, notification()) }
        }
    }

    private inner class Listener(
        private val run: Session,
    ) : DvripLightingClient.AlarmListener {
        private val journal = AlarmJournal()
        private val alertFilter = CameraAlertFilter()
        private val alerts = CameraEventNotifications(this@CameraObservationService)

        override fun ready() {
            main.post {
                if (sessions[run.lease.token] === run && !run.cancelled.get()) {
                    run.endAt = System.currentTimeMillis() + run.duration * 1000L
                    refreshNotification()
                }
            }
        }

        override fun event(
            channel: Int?,
            code: String?,
            status: String,
        ) {
            if (run.cancelled.get()) return
            val now = SystemClock.elapsedRealtime()
            val event = journal.record(channel, code, status, now, System.currentTimeMillis()) ?: return
            if (CameraEventStore.append(this@CameraObservationService, run.id, event) == null) {
                throw IOException("Persistent history unavailable")
            }
            if (alertFilter.admit(event, run.policy, now) && !run.cancelled.get()) alerts.post(run.id, event)
        }
    }

    private fun observe(run: Session) {
        var result = getString(R.string.events_bg_finished)
        try {
            cameraRequest {
                if (run.cancelled.get()) return
                val camera = CameraVault(this).read(run.id) ?: throw IOException("Camera removed")
                // Recheck the resolved address here even if both starts passed the UI check together.
                if (!run.lease.bindHost(camera.host())) {
                    result = getString(R.string.events20_host_busy)
                    return
                }
                val client = DvripLightingClient(this, camera, false)
                run.client = client
                if (run.cancelled.get()) return
                val login = CameraVault.controlLogin(this, camera)
                client.monitorAlarms(login.user, login.password, run.duration, Listener(run))
            }
        } catch (e: IOException) {
            result =
                run.lease.host?.let { DvripFeedback.status(this, it) }
                    ?: getString(cameraError(e, R.string.events_bg_failed))
        } finally {
            runCatching { run.client?.close() }
            run.client = null
            main.post { finishObservation(run, result) }
        }
    }

    private fun finishObservation(
        run: Session,
        message: String,
    ) {
        run.lease.close()
        if (sessions.remove(run.lease.token) !== run) return
        publishSessions()
        if (!run.cancelled.get()) notifyResult(run.lease.slot, message)
        if (sessions.isEmpty()) stopIdle() else refreshNotification()
    }

    private fun notifyResult(
        slot: Int,
        message: String,
    ) {
        if (!CameraEventNotifications(this).allowed()) return
        runCatching {
            val result = Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(getString(R.string.events20_session, slot))
                .setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setVisibility(Notification.VISIBILITY_SECRET)
                .setAutoCancel(true)
                .setTimeoutAfter(RESULT_LIFETIME_MS)
                .build()
            getSystemService(NotificationManager::class.java)?.notify(RESULT_ID + slot, result)
        }
    }

    private fun stopIdle() {
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        stopSelfResult(lastStart)
    }

    private fun publishSessions() {
        active.value = sessions.values.associate { it.id to it.lease }
    }

    private fun cancelAll() {
        sessions.values.forEach { it.cancel() }
        sessions.clear()
        publishSessions()
        // The worker still owns its lease until its socket is closed, including service teardown.
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        cancelAll()
        stopIdle()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        cancelAll()
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private val active = MutableStateFlow<Map<String, ObservationAdmission.Lease>>(emptyMap())
        val running = active.asStateFlow()
        private const val START = "myicsee.observation.START"
        private const val STOP = "myicsee.observation.STOP"
        private const val ID = "camera_id"
        private const val PROFILE = "alert_profile"
        private const val DURATION = "duration_seconds"
        private const val CHANNEL = "camera_observation_v1"
        private const val STATUS_ID = 8200
        private const val RESULT_ID = 8202

        fun blocksArchive(
            cameraId: String,
            host: String?,
        ): Boolean = ObservationAdmission.shared.observing(cameraId, host)

        fun canStart(context: Context): Boolean {
            if (!CameraEventNotifications(context).allowed()) return false
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            return runCatching {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL,
                        context.getString(R.string.events_bg_channel),
                        NotificationManager.IMPORTANCE_LOW,
                    ),
                )
                nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
            }.getOrDefault(false)
        }

        fun launch(
            context: Context,
            camera: CameraProfile,
            profile: AlarmPolicy,
            duration: Int,
        ): Boolean {
            if (!ObservationAdmission.shared.canObserve(camera.id, camera.host()) ||
                duration !in ObservationPolicy.durations ||
                !canStart(context)
            ) return false
            return runCatching {
                context.startForegroundService(
                    Intent(context, CameraObservationService::class.java)
                        .setAction(START)
                        .putExtra(ID, camera.id)
                        .putExtra(PROFILE, profile.name)
                        .putExtra(DURATION, duration),
                ) != null
            }.getOrDefault(false)
        }

        private fun stopIntent(
            context: Context,
            token: String,
        ): Intent = Intent(context, CameraObservationService::class.java).setAction(STOP).setIdentifier(token)

        fun stopSession(
            context: Context,
            lease: ObservationAdmission.Lease,
        ): Boolean = runCatching { context.startService(stopIntent(context, lease.token)) != null }.getOrDefault(false)

        @JvmStatic fun stopIfCamera(
            context: Context,
            id: String,
        ) {
            ObservationAdmission.shared.owner(id, null)?.let { stopSession(context, it) }
        }
    }
}
