package myicsee.core

import java.io.IOException

private const val DEADLINE_MS = 135_000L
private const val EXTENDED_FRAMES = 14_400
private const val EXTENDED_MIB = 512L
private const val EXTENDED_MS = 120_000L
private const val EXTENDED_PACKETS = 262_144
private const val KIBIBYTE = 1024
private const val MAX_PACKET_SIZE = 65536
private const val NORMAL_FRAMES = 300
private const val NORMAL_MIB = 256L
private const val NORMAL_MS = 20_000L
private const val NORMAL_PACKETS = 65_536

/** Finite diagnostic presets. Deadline includes handshake, media and teardown. */
class RtspProbeLimits private constructor(
    val maxFrames: Int,
    val playDurationMs: Long?,
    val hardDeadlineMs: Long,
    internal val maxPackets: Int,
    internal val maxBytes: Long,
) {
    companion object {
        fun short(maxFrames: Int = 60): RtspProbeLimits {
            require(maxFrames in 1..NORMAL_FRAMES)
            return RtspProbeLimits(maxFrames, null, NORMAL_MS, NORMAL_PACKETS, NORMAL_MIB * KIBIBYTE * KIBIBYTE)
        }

        fun extended() =
            RtspProbeLimits(
                EXTENDED_FRAMES,
                EXTENDED_MS,
                DEADLINE_MS,
                EXTENDED_PACKETS,
                EXTENDED_MIB * KIBIBYTE * KIBIBYTE,
            )
    }
}

/** Single-worker counters for the media loop, starting at successful PLAY. */
class DiagnosticRunBudget(
    private val limits: RtspProbeLimits,
    private val startedMs: Long,
) {
    init {
        require(startedMs >= 0)
    }

    var frames = 0
        private set
    private var packets = 0
    private var bytes = 0L

    fun reached(nowMs: Long): Boolean {
        require(nowMs >= startedMs)
        return frames >= limits.maxFrames || limits.playDurationMs?.let { nowMs - startedMs >= it } == true
    }

    fun frame() {
        check(frames < limits.maxFrames)
        frames++
    }

    fun read(size: Int) {
        require(size in 0..MAX_PACKET_SIZE)
        if (packets >= limits.maxPackets ||
            size > limits.maxBytes - bytes
        ) {
            throw IOException("Diagnostic media budget exceeded")
        }
        packets++
        bytes += size
    }
}
