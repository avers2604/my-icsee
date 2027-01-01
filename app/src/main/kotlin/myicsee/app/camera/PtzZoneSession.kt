package myicsee.app.camera

import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import myicsee.app.R
import myicsee.core.DetectionZones
import myicsee.core.PersonObservation
import myicsee.core.ZoneKind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** One opt-in and one possible recall. The worker never owns a view or chooses another camera. */
internal class PtzZoneSession(
    private val target: VisionTarget,
    private val request: PtzZoneRequest,
) : AutoCloseable {
    private val context = target.frame.context.applicationContext
    private val owner = target.camera
    private val prefs = PtzCalibration(context, owner.id)
    private val opened = SystemClock.elapsedRealtime()
    private var button: Button? = null
    private class Hint(val position: PtzZonePosition, val captured: Long)

    @Volatile private var closed = false
    @Volatile private var entry: PtzZoneEntry? = null
    @Volatile private var hint: Hint? = null
    private val approved = AtomicReference<Hint?>()
    private val cancelled = CountDownLatch(1)
    @Volatile private var client: OnvifMediaClient? = null
    @Volatile private var trackingCheck: DvripLightingClient? = null
    @Volatile private var moving: PtzManualMove? = null

    private fun networkValid() = !closed && CameraReachability.network(context, owner) == target.network

    /** Background thread, called once after the model and saved detection zones are ready. */
    fun prepare(zones: DetectionZones): Int {
        if (closed || zones.boxes(ZoneKind.INCLUDE).isEmpty()) return R.string.ptz20_bind_first
        if (!networkValid() || request.motorLens !in 0..1) return R.string.vision_need_frame
        if (request.automatic && (!target.supportsPan() || request.motorLens != 0)) return R.string.ptz20_firmware
        val camera = if (request.motorLens == 0) owner else owner.secondLens() ?: return R.string.ptz20_bind_first
        val source = if (request.motorLens == 0) owner.firstSource else owner.secondSource
        val session = OnvifMediaClient(
            context, OnvifDiscovery.Result(camera.host(), camera.deviceService),
            camera.user, camera.password, expectedNetwork = target.network, cameraId = camera.id,
        )
        client = session
        if (closed) {
            session.close()
            return R.string.vision_need_frame
        }
        session.preparePtz(camera.profileToken, source)
        if (request.automatic && !session.singleMotorSource) return R.string.ptz20_multi_guard
        val motor = PtzCalibration.tag("onvif", session.motorIdentity.ifEmpty { camera.profileToken }, source)
        val presets = session.presets()
        val positions = PtzZoneLink.available(motor, target.lens, zones).mapNotNull { link ->
            link.resolve(prefs.read(link.key), presets)?.let { PtzZonePosition(link, it) }
        }
        if (positions.isEmpty()) return R.string.ptz20_bind_first
        entry = PtzZoneEntry(opened, positions)
        return 0
    }

    /** Read-only firmware check just before the sole automatic recall. No fallback login or writes. */
    private fun firmwareIdle(): Boolean {
        if (!target.supportsPan() || !networkValid()) return false
        val access = CameraVault.reusableAccess(context, owner)
        val check = DvripLightingClient(context, owner, access.compatible)
        trackingCheck = check
        return try {
            check.use {
                if (closed) return false
                val state = it.personTracking(access.profile.user, access.profile.password) { _, _ ->
                    PersonTracking.Action.READ
                }
                PtzZoneEntry.allowAutomatic(target.supportsPan(), state.tracking) && networkValid()
            }
        } finally {
            trackingCheck = null
        }
    }

    fun observe(observation: PersonObservation, captured: Long): Int {
        val gate = entry ?: return R.string.ptz20_bind_first
        val now = SystemClock.elapsedRealtime()
        if (closed || gate.expired(now)) return R.string.ptz20_arm_done
        val position = gate.observe(observation, captured, now)
        val decision = approved.getAndSet(null)
        hint = null
        if (position == null) return 0
        if (!request.automatic &&
            (decision == null || decision.position !== position || now - decision.captured !in 0L..PtzZoneEntry.FRESH_MS)
        ) {
            hint = Hint(position, captured)
            return 0
        }
        if (!gate.take(position, captured, now)) return 0
        if (request.automatic && !runCatching { firmwareIdle() }.getOrDefault(false)) return R.string.ptz20_firmware
        return move(position, captured, gate)
    }

    private fun move(position: PtzZonePosition, captured: Long, gate: PtzZoneEntry): Int {
        val session = client ?: return R.string.vision_need_frame
        val link = position.link
        val guard = PtzManualMove(
            valid = {
                !closed && gate.fresh(captured, SystemClock.elapsedRealtime()) && target.clock.get() >= captured &&
                    link.resolve(prefs.read(link.key), session.presets()) === position.preset
            },
            stop = session::stopPatrol,
        )
        moving = guard
        session.manualMove = guard
        try {
            if (closed || !networkValid() || !gate.fresh(captured, SystemClock.elapsedRealtime())) {
                return R.string.ptz20_expired
            }
            session.gotoPreset(position.preset)
            // GotoPreset acknowledges acceptance, not arrival. Keep Stop available during early travel.
            cancelled.await(PtzPulse.HOLD_SECONDS.toLong(), TimeUnit.SECONDS)
            return R.string.ptz20_recalled
        } finally {
            guard.finish()
            moving = null
            session.manualMove = null
        }
    }

    /** Main thread. A suggestion must still be confirmed in the next analysis pass. */
    fun showHint() {
        if (closed || request.automatic) return
        val latest = hint
        if (latest == null) {
            button?.visibility = View.GONE
            return
        }
        val host = target.frame
        val show = button ?: Button(host.context).also {
            host.addView(it, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
            ))
            it.isAllCaps = false
            it.filterTouchesWhenObscured = true
            button = it
        }
        show.text = context.getString(R.string.ptz20_suggest, latest.position.preset.name)
        show.visibility = View.VISIBLE
        show.setOnClickListener {
            if (!closed && hint === latest && target.current() && host.hasWindowFocus() &&
                entry?.fresh(latest.captured, SystemClock.elapsedRealtime()) == true
            ) approved.compareAndSet(null, latest)
            show.visibility = View.GONE
        }
    }

    override fun close() {
        closed = true
        entry?.close()
        approved.set(null)
        moving?.cancel()
        cancelled.countDown()
        trackingCheck?.close()
        client?.close()
        button?.let { target.frame.removeView(it) }
        button = null
    }
}
