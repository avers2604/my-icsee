package myicsee.app.camera

import myicsee.app.camera.DvripSmartField.HUMAN
import myicsee.app.camera.DvripSmartField.TRACKING

/**
 * Detection and tracking are independent. Require a separate confirmation per change.
 * Never send motor commands or retry an uncertain write.
 */
internal object PersonTracking {
    private const val ENABLE_WRITE = 3
    private const val CHECK_PERSON = 4
    private const val CHECK_TRACK = 5
    private const val CHECK_STOP = 3

    interface Port {
        @Throws(Exception::class)
        fun read(
            seq: Int,
            field: DvripSmartField,
        ): Any?

        @Throws(Exception::class)
        fun write(
            seq: Int,
            field: DvripSmartField,
            original: Any?,
            expected: Int,
            target: Int,
        ): Boolean
    }

    enum class Action { READ, ENABLE_HUMAN, START, STOP }

    enum class Result { OBSERVED, VERIFIED, CONFLICT, UNCERTAIN }

    class State(
        @JvmField val human: Int?,
        @JvmField val tracking: Int?,
        @JvmField val result: Result,
    ) {
        fun next(): Action =
            when {
                result == Result.UNCERTAIN || result == Result.CONFLICT -> Action.READ
                tracking == 1 -> Action.STOP
                human == null || tracking == null -> Action.READ
                human == 0 -> Action.ENABLE_HUMAN
                else -> Action.START
            }
    }

    // Each successful Enable/Start consumes two fresh reads, one write and two verification reads.
    // Stop only checks the tracking field and always terminates this connection.
    const val MAX_CHOICES = 3
    private const val OBSERVATION = 2
    private const val LAST_OFFSET = OBSERVATION + (MAX_CHOICES - 1) * CHECK_TRACK
    const val LAST_WRITE = LAST_OFFSET + 2
    const val LAST_READ = LAST_OFFSET + CHECK_STOP

    fun allowsWrite(
        seq: Int,
        field: DvripSmartField,
        target: Int,
    ): Boolean {
        val firstStop = OBSERVATION + 2
        val firstEnable = OBSERVATION + ENABLE_WRITE
        return when {
            field == TRACKING && target == 0 -> seq in setOf(firstStop, firstStop + CHECK_TRACK, LAST_WRITE)
            field == HUMAN && target == 1 -> seq == firstEnable
            field == TRACKING && target == 1 -> seq == firstEnable || seq == firstEnable + CHECK_TRACK
            else -> false
        }
    }

    private class Continued(
        private val port: Port,
        private val offset: Int,
    ) : Port {
        override fun read(
            seq: Int,
            field: DvripSmartField,
        ) = port.read(offset + seq, field)

        override fun write(
            seq: Int,
            field: DvripSmartField,
            original: Any?,
            expected: Int,
            target: Int,
        ) = port.write(offset + seq, field, original, expected, target)
    }

    fun session(
        port: Port,
        choose: (State) -> Action,
    ): State {
        var shown = run(port, null, Action.READ)
        var index = 0
        while (index < MAX_CHOICES && shown.next() != Action.READ) {
            val action = choose(shown)
            val continued = Continued(port, OBSERVATION + index * CHECK_TRACK)
            shown = run(continued, shown, action)
            index++
            if (action == Action.READ || action == Action.STOP || shown.result != Result.VERIFIED) break
        }
        return shown
    }

    private fun unknown(result: Result) = State(null, null, result)

    @JvmStatic
    @Throws(Exception::class)
    fun run(
        port: Port,
        shown: State?,
        action: Action,
    ): State {
        if (action != Action.READ && shown?.next() != action) return unknown(Result.CONFLICT)
        // Stopping does not depend on access to the human-detection section.
        if (action == Action.STOP) return stop(port)
        val human = port.read(1, HUMAN)
        val track = port.read(2, TRACKING)
        val fresh = State(HUMAN.read(human), TRACKING.read(track), Result.OBSERVED)
        if (action == Action.READ) return fresh
        return applyChange(port, shown, action, fresh, if (action == Action.ENABLE_HUMAN) human else track)
    }

    private fun applyChange(
        port: Port,
        shown: State?,
        action: Action,
        fresh: State,
        original: Any?,
    ): State {
        if (action != fresh.next() ||
            shown?.tracking != fresh.tracking ||
            shown?.human != fresh.human
        ) {
            return unknown(Result.CONFLICT)
        }
        val detect = action == Action.ENABLE_HUMAN
        return verify {
            val written = port.write(ENABLE_WRITE, if (detect) HUMAN else TRACKING, original, 0, 1)
            if (!written) return@verify null
            val seenHuman = HUMAN.read(port.read(CHECK_PERSON, HUMAN))
            val seenTrack = TRACKING.read(port.read(CHECK_TRACK, TRACKING))
            State(
                seenHuman,
                seenTrack,
                Result.VERIFIED,
            ).takeIf { seenHuman == 1 && seenTrack == (if (detect) 0 else 1) }
        }
    }

    private fun stop(port: Port): State {
        val track = port.read(1, TRACKING)
        if (TRACKING.read(track) != 1) return unknown(Result.CONFLICT)
        return verify {
            if (!port.write(2, TRACKING, track, 1, 0)) return@verify null
            State(null, 0, Result.VERIFIED).takeIf { TRACKING.read(port.read(CHECK_STOP, TRACKING)) == 0 }
        }
    }

    private fun verify(action: () -> State?): State =
        try {
            action() ?: unknown(Result.UNCERTAIN)
        } catch (_: Exception) {
            // Any exception once a write starts leaves the result unknown.
            unknown(Result.UNCERTAIN)
        }
}
