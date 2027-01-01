package myicsee.app.camera

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import myicsee.app.R
import myicsee.app.camera.DvripLightingClient.Change
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import java.util.concurrent.ConcurrentHashMap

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

/** Read-only on a multi-channel recorder, unknown switch, or a switch that no longer matches its expected state. */
internal object VisionLightCommand {
    private class Skip : Exception()

    fun enable(
        port: DvripLightSession.Port,
        allowed: () -> Boolean,
    ): Change = change(port, false, allowed)

    fun disable(
        port: DvripLightSession.Port,
        allowed: () -> Boolean,
    ): Change = change(port, true, allowed)

    private fun change(port: DvripLightSession.Port, expected: Boolean, allowed: () -> Boolean): Change {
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
                if (status.quickWhite != expected || !allowed()) throw Skip()
                DvripLightSession.Action.QUICK
            }.outcome ?: Change.NOT_SENT
        } catch (_: Skip) {
            Change.NOT_SENT
        }
    }
}

/** Lease exists only in memory. Explicit control or a replacement session invalidates it. */
internal object VisionLightOwner {
    private val tokens = ConcurrentHashMap<String, Any>()
    fun take(host: String, token: Any) { tokens[host] = token }
    fun holds(host: String, token: Any) = tokens[host] === token
    fun retire(host: String, token: Any) { tokens.remove(host, token) }
    fun cancel(host: String) { tokens.remove(host) }
}

/** Require a continuous empty view after our own verified write. Stale video is not evidence of absence. */
internal class LightDeparture {
    private var armed = false
    private var attempted = false
    private var first = -1L
    private var last = -1L

    @Synchronized
    fun enabled(result: Change) {
        armed = result == Change.VERIFIED && !attempted
    }

    @Synchronized
    fun observe(state: PersonState, captured: Long, now: Long): Boolean {
        if (!armed) return false
        if (state != PersonState.ABSENT || captured <= last || now - captured !in 0L..LIGHT_FRESH_MS) {
            first = -1L
            if (attempted) armed = false
            last = maxOf(captured, last)
            return false
        }
        if (first < 0 || captured - last > MAX_GAP) {
            first = captured
            if (attempted) armed = false
        }
        last = captured
        if (attempted || captured - first < WAIT) return false
        attempted = true
        return true
    }

    @Synchronized
    fun current(now: Long) = armed && attempted && now - last in 0L..LIGHT_FRESH_MS

    companion object {
        private const val MAX_GAP = 750L
        private const val WAIT = 5_000L
    }
}

/** Network I/O never blocks frame analysis. Stopping the view retires the socket. */
internal class VisionLight(
    private val target: VisionTarget,
    private val autoOff: Boolean = false,
) : AutoCloseable {
    private val app = target.frame.context.applicationContext
    private val host = target.camera.host()
    private val token = Any()
    private val main = Handler(Looper.getMainLooper())
    private val policy = VisionLightPolicy(SystemClock.elapsedRealtime())
    private val departure = LightDeparture()
    private val vault = CameraVault(app)
    private val revision = vault.controlRevision(target.camera.id)
    private var needsCheck = false
    @Volatile private var closed = false
    @Volatile private var client: DvripLightingClient? = null

    fun observe(result: PersonObservation, captured: Long) {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        when {
            policy.observe(result, captured, now) -> send(false)
            autoOff && departure.observe(result.state, captured, now) -> send(true)
        }
    }

    private fun send(turnOff: Boolean) {
        Thread({
            val attempt = runCatching { transact(turnOff) }
            val result = attempt.getOrNull()
            main.post {
                if (turnOff) {
                    VisionLightOwner.retire(host, token)
                    needsCheck = false
                    if (!closed) notice(if (result == Change.VERIFIED) R.string.light29_off else R.string.light29_manual)
                } else if (result == Change.VERIFIED && autoOff && !closed && VisionLightOwner.holds(host, token)) {
                    needsCheck = true
                    departure.enabled(result)
                    notice(R.string.light29_wait)
                } else {
                    VisionLightOwner.retire(host, token)
                    when {
                        !closed && attempt.exceptionOrNull() is ControlReviewRequired -> notice(R.string.control30_review)
                        result == Change.UNCERTAIN -> notice(R.string.light29_manual)
                        result == Change.VERIFIED -> notice(R.string.vision26_light_verified)
                        !closed -> notice(if (result == Change.NOT_SENT) R.string.vision26_light_skip else R.string.vision26_light_failed)
                        else -> Unit
                    }
                }
            }
        }, "MyICSee-person-light").start()
    }

    private fun notice(message: Int) = Toast.makeText(app, message, Toast.LENGTH_LONG).show()

    private fun allowed(turnOff: Boolean): Boolean {
        if (closed || CameraReachability.network(app, target.camera) != target.network) return false
        if (autoOff && (revision == null || revision != vault.controlRevision(target.camera.id) ||
            !VisionLightOwner.holds(host, token))) return false
        val now = SystemClock.elapsedRealtime()
        val valid = if (turnOff) departure.current(now) else policy.current(now)
        return !closed && now - target.clock.get() in 0L..LIGHT_FRESH_MS && valid
    }

    private fun transact(turnOff: Boolean): Change {
        if (closed) return Change.NOT_SENT
        val camera = target.camera
        val access = CameraVault.reusableAccess(app, camera)
        val session = DvripLightingClient(app, camera, access.compatible)
        client = session
        return try {
            if (!turnOff && autoOff) VisionLightOwner.take(host, token)
            if (!allowed(turnOff)) return Change.NOT_SENT
            session.personLight(access.profile.user, access.profile.password, target.network, turnOff) { allowed(turnOff) }
        } finally {
            session.close()
            client = null
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        VisionLightOwner.retire(host, token)
        client?.close()
        if (needsCheck) notice(R.string.light29_manual)
    }
}
