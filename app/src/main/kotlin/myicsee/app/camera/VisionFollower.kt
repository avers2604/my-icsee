package myicsee.app.camera

import android.os.SystemClock
import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.Step
import myicsee.core.PersonObservation
import myicsee.core.PersonState

private const val PAN_INTERVAL_MS = 1800L
private const val MAX_MOVES = 6
private const val PAN_LEFT = .28f
private const val PAN_RIGHT = .72f
private const val MAX_FRAME_AGE_MS = 500L
private const val MAX_ARM_MS = 60_000L

/** Only fresh, unique, confirmed detections can produce one finite RelativeMove at a time. */
internal class VisionMotion(
    private val armedAt: Long,
) {
    private var moved = 0
    private var lastMove = -1L
    private var lastSample = -1L
    private var pending: Direction? = null

    fun expired(now: Long) = moved >= MAX_MOVES || now - armedAt !in 0L until MAX_ARM_MS

    fun step(
        result: PersonObservation,
        captured: Long,
        now: Long,
    ): Direction? {
        if (expired(now)) return null
        val fresh = now - captured in 0L..MAX_FRAME_AGE_MS && captured > lastSample
        if (!fresh || lastSample < 0 || captured - lastSample > MAX_FRAME_AGE_MS) pending = null
        val allowed = lastMove < 0 || captured - lastMove >= PAN_INTERVAL_MS
        val direction = if (fresh && allowed) direction(result) else null
        if (fresh) lastSample = captured
        val ready = direction != null && pending == direction
        pending = if (ready) null else direction
        if (ready) {
            lastMove = now
            moved++
        }
        return direction.takeIf { ready }
    }

    private fun direction(result: PersonObservation): Direction? {
        val box = result.box ?: return null
        val x = (box.left + box.right) / 2f
        return when {
            result.state != PersonState.PRESENT -> null
            x < PAN_LEFT -> Direction.LEFT
            x > PAN_RIGHT -> Direction.RIGHT
            else -> null
        }
    }
}

internal class VisionFollower(
    private val target: VisionTarget,
) : AutoCloseable {
    @Volatile private var client: OnvifMediaClient? = null

    @Volatile private var closed = false
    private val motion = VisionMotion(SystemClock.elapsedRealtime())

    fun prepare() {
        check(!closed && target.supportsPan())
        val camera = target.camera
        val session =
            OnvifMediaClient(
                target.frame.context.applicationContext,
                OnvifDiscovery.Result(camera.host(), camera.deviceService),
                camera.user,
                camera.password,
                expectedNetwork = target.network,
                cameraId = camera.id,
            )
        client = session
        if (closed) {
            session.close()
            return
        }
        session.preparePtz(camera.profileToken)
        check(session.supports(Step.SMALL))
    }

    fun accept(
        observation: PersonObservation,
        captured: Long,
    ): Boolean {
        val now = SystemClock.elapsedRealtime()
        val step = motion.step(observation, captured, now)
        if (!closed && step != null && target.clock.get() >= captured) {
            val session = checkNotNull(client)
            session.allowRelativeMove = {
                !closed &&
                    target.clock.get() >= captured &&
                    SystemClock.elapsedRealtime() - captured in 0L..MAX_FRAME_AGE_MS
            }
            session.move(step, Step.SMALL)
        }
        return !closed && !motion.expired(SystemClock.elapsedRealtime())
    }

    override fun close() {
        closed = true
        client?.close()
        client = null
    }
}
