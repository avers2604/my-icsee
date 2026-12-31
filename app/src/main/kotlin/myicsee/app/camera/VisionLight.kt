package myicsee.app.camera

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import myicsee.app.R
import myicsee.app.camera.DvripLightingClient.Change
import myicsee.core.PersonObservation
import myicsee.core.PersonState

private const val LIGHT_ARM_MS = 60_000L
private const val LIGHT_FRESH_MS = 500L
private const val LIGHT_CONFIRM_MS = 180L

/**
 * Runs after the local, zone-aware three-frame gate. A fourth, independent
 * observation is required. Losing this person cancels a pending transaction.
 * One attempt per explicit opt-in, including a failed login or lost reply.
 */
internal class VisionLightPolicy(
    private val armedAt: Long,
) {
    private var last = -1L
    private var confirmedSince = -1L
    private var started = false
    private var retired = false

    @Synchronized
    fun observe(
        result: PersonObservation,
        captured: Long,
        now: Long,
    ): Boolean {
        if (retired) return false
        if (now - armedAt !in 0L until LIGHT_ARM_MS) {
            retired = true
            return false
        }
        val fresh = captured >= armedAt && captured > last && now - captured in 0L..LIGHT_FRESH_MS
        if (!fresh || result.state != PersonState.PRESENT || result.box == null) {
            if (started) retired = true
            confirmedSince = -1L
            if (fresh) last = captured
            return false
        }
        if (confirmedSince < 0 || captured - last > LIGHT_FRESH_MS) {
            if (started) retired = true
            confirmedSince = captured
        }
        last = captured
        if (started || captured - confirmedSince < LIGHT_CONFIRM_MS) return false
        started = true
        return true
    }

    @Synchronized
    fun current(now: Long): Boolean =
        started && !retired && now - armedAt in 0L until LIGHT_ARM_MS && now - last in 0L..LIGHT_FRESH_MS
}

/** Read-only on a multi-channel recorder, unknown switch, or already lit camera. */
internal object VisionLightCommand {
    private class Skip : Exception()

    fun enable(
        port: DvripLightSession.Port,
        allowed: () -> Boolean,
    ): Change {
        if (!allowed()) return Change.NOT_SENT
        // The regular session rechecks the input count, support and switch.
        // Recheck the live detection after those reads, just before writing.
        val guarded = object : DvripLightSession.Port by port {
            override fun applyLight(
                packet: ByteArray,
                seq: Int,
                matches: (Any?) -> Boolean,
            ): Change =
                if (allowed()) port.applyLight(packet, seq, matches) else Change.NOT_SENT
        }
        return try {
            DvripLightSession.run(guarded) { status ->
                if (status.quickWhite != false || !allowed()) throw Skip()
                DvripLightSession.Action.QUICK
            }.outcome ?: Change.NOT_SENT
        } catch (_: Skip) {
            Change.NOT_SENT
        }
    }
}

/** Network I/O never blocks frame analysis. Stopping the view retires the socket. */
internal class VisionLight(
    private val target: VisionTarget,
) : AutoCloseable {
    private val app = target.frame.context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val policy = VisionLightPolicy(SystemClock.elapsedRealtime())
    @Volatile private var closed = false
    @Volatile private var client: DvripLightingClient? = null

    fun observe(
        result: PersonObservation,
        captured: Long,
    ) {
        if (!closed && policy.observe(result, captured, SystemClock.elapsedRealtime())) {
            Thread({
                val message = runCatching { enable() }.getOrDefault(R.string.vision26_light_failed)
                main.post {
                    if (!closed) Toast.makeText(app, message, Toast.LENGTH_LONG).show()
                }
            }, "MyICSee-person-light").start()
        }
    }

    private fun allowed(): Boolean {
        if (closed || CameraReachability.network(app, target.camera) != target.network) return false
        val now = SystemClock.elapsedRealtime()
        return !closed && now - target.clock.get() in 0L..LIGHT_FRESH_MS && policy.current(now)
    }

    private fun enable(): Int {
        val camera = target.camera
        val access = CameraVault.controlAccess(app, camera)
        val session = DvripLightingClient(app, camera, access.compatible)
        client = session
        return try {
            if (!allowed()) return R.string.vision26_light_skip
            when (session.personLight(access.profile.user, access.profile.password, target.network, ::allowed)) {
                Change.VERIFIED -> R.string.vision26_light_verified
                Change.UNCERTAIN -> R.string.camera_white_uncertain
                Change.NOT_SENT -> R.string.vision26_light_skip
            }
        } finally {
            session.close()
            client = null
        }
    }

    override fun close() {
        closed = true
        client?.close()
    }
}
