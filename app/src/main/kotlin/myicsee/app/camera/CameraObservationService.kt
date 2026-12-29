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
import myicsee.app.R
import myicsee.core.AlarmJournal
import myicsee.core.AlarmPolicy
import myicsee.core.CameraAlertFilter
import myicsee.core.ObservationAdmission
import myicsee.core.ObservationPolicy
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private const val RESULT_LIFETIME_MS = 60000L

/** Explicit foreground-service session for one saved LAN camera. Never restarts automatically. */
internal class CameraObservationService : Service() {
    private class Session(
        val id: String,
        val policy: AlarmPolicy,
        val lease: ObservationAdmission.Lease,
    ) {
        val token = UUID.randomUUID().toString()
        val cancelled = AtomicBoolean(false)

        @Volatile var client: DvripLightingClient? = null

        fun cancel() {
            cancelled.set(true)
            runCatching { client?.close() }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var current: Session? = null
    private var foreground = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when {
            intent?.action == STOP -> handleStop(intent)
            current == null -> startObservation(intent)
        }
        return START_NOT_STICKY
    }

    private fun handleStop(intent: Intent) {
        val running = current
        if (running != null && intent.getStringExtra(TOKEN) == running.token) {
            stopRun()
        } else if (running == null) {
            stopSelf()
        }
    }

    private fun startObservation(intent: Intent?) {
        val id = intent?.getStringExtra(ID)
        val profile = intent?.getStringExtra(PROFILE)
        if (intent?.action != START || !ObservationPolicy.validCamera(id) || !ObservationPolicy.validProfile(profile)) {
            stopSelf()
            return
        }
        val cameraId = checkNotNull(id)
        val lease = ObservationAdmission.shared.tryObserve(cameraId)
        if (lease == null) {
            stopSelf()
            return
        }
        val run = Session(cameraId, AlarmPolicy.valueOf(checkNotNull(profile)), lease)
        current = run
        val started =
            runCatching {
                check(canStart(this))
                startForeground(
                    STATUS_ID,
                    notification(run, R.string.events_bg_connecting),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
                )
                foreground = true
                Thread({ observe(run) }, "MyICSee-background-events").start()
            }.onFailure { if (it !is RuntimeException) throw it }.isSuccess
        if (!started) {
            lease.close()
            stopRun()
        }
    }

    private fun notification(
        run: Session,
        status: Int,
    ): Notification {
        val stop = Intent(this, CameraObservationService::class.java).setAction(STOP).putExtra(TOKEN, run.token)
        val pending =
            PendingIntent.getService(
                this,
                run.token.hashCode(),
                stop,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return Notification
            .Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(getString(R.string.events_title))
            .setContentText(getString(status))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(Notification.Action.Builder(null, getString(R.string.events_stop), pending).build())
            .build()
    }

    private fun observe(run: Session) {
        var result = getString(R.string.events_bg_finished)
        var host: String? = null
        val journal = AlarmJournal()
        val alertFilter = CameraAlertFilter()
        try {
            cameraRequest {
                if (run.cancelled.get()) return
                val camera = CameraVault(this).read(run.id) ?: throw IOException("Camera removed")
                host = camera.host().also(run.lease::bindHost)
                val client = DvripLightingClient(this, camera, false)
                run.client = client
                if (run.cancelled.get()) {
                    client.close()
                    return
                }
                val alerts = CameraEventNotifications(this)
                val login = CameraVault.controlLogin(this, camera)
                client.monitorAlarms(
                    login.user,
                    login.password,
                    ObservationPolicy.DURATION_SECONDS,
                    object : DvripLightingClient.AlarmListener {
                        override fun ready() {
                            main.post {
                                if (current === run && !run.cancelled.get()) {
                                    getSystemService(
                                        NotificationManager::class.java,
                                    )?.notify(STATUS_ID, notification(run, R.string.events_bg_monitoring))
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
                            if (alertFilter.admit(event, run.policy, now) &&
                                !run.cancelled.get()
                            ) {
                                alerts.post()
                            }
                        }
                    },
                )
            }
        } catch (e: IOException) {
            result =
                host?.let { DvripFeedback.status(this, it) }
                    ?: getString(cameraError(e, R.string.events_bg_failed))
        } finally {
            runCatching { run.client?.close() }
            run.client = null
            val message = result
            main.post {
                try {
                    if (current === run && !run.cancelled.get()) {
                        notifyResult(message)
                        stopRun()
                    }
                } finally {
                    run.lease.close()
                }
            }
        }
    }

    private fun notifyResult(message: String) {
        val nm = getSystemService(NotificationManager::class.java)
        if (CameraEventNotifications(this).allowed()) {
            runCatching {
                nm?.notify(
                    RESULT_ID,
                    Notification
                        .Builder(this, CHANNEL)
                        .setSmallIcon(
                            android.R.drawable.ic_dialog_info,
                        ).setContentTitle(getString(R.string.events_title))
                        .setContentText(message)
                        .setStyle(Notification.BigTextStyle().bigText(message))
                        .setVisibility(Notification.VISIBILITY_SECRET)
                        .setAutoCancel(true)
                        .setTimeoutAfter(RESULT_LIFETIME_MS)
                        .build(),
                )
            }
        }
    }

    private fun stopRun() {
        current?.cancel()
        current = null
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopRun()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        current?.cancel()
        current = null
        if (foreground) stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val START = "myicsee.observation.START"
        private const val STOP = "myicsee.observation.STOP"
        private const val ID = "camera_id"
        private const val PROFILE = "alert_profile"
        private const val TOKEN = "session_token"
        private const val CHANNEL = "camera_observation_v1"
        private const val STATUS_ID = 8200
        private const val RESULT_ID = 8202
        val activeCameraId: String? get() = ObservationAdmission.shared.activeCameraId()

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
            id: String,
            profile: AlarmPolicy,
        ): Boolean {
            if (ObservationAdmission.shared.isBusy() ||
                !ObservationPolicy.validCamera(
                    id,
                ) ||
                !canStart(context)
            ) {
                return false
            }
            return runCatching {
                context.startForegroundService(
                    Intent(context, CameraObservationService::class.java)
                        .setAction(START)
                        .putExtra(ID, id)
                        .putExtra(PROFILE, profile.name),
                ) != null
            }.getOrDefault(false)
        }

        private fun stop(context: Context) {
            context.stopService(Intent(context, CameraObservationService::class.java))
        }

        @JvmStatic fun stopIfCamera(
            context: Context,
            id: String,
        ) {
            if (activeCameraId == id) runCatching { stop(context) }
        }
    }
}
