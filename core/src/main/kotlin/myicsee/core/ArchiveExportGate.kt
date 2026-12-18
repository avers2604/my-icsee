package myicsee.core

import java.time.Duration
import java.time.LocalDateTime

private const val MAX_CLIP_SECONDS = 60
private const val MAX_EDGE = 8192
private const val MAX_FPS = 31
private const val MIN_EDGE = 8
private const val NS_PER_US = 1000L
private const val US_PER_SECOND = 1_000_000L

/** Conservative, video-only export: one stable format, explicit camera-local interval. */
class ArchiveExportGate(
    private val from: LocalDateTime,
    private val until: LocalDateTime,
) {
    sealed interface Decision {
        data object Drop : Decision

        data class Write(
            val ptsUs: Long,
        ) : Decision

        data object End : Decision
    }

    data class Format(
        val codec: String,
        val width: Int,
        val height: Int,
        val fps: Int,
    )

    private var format: Format? = null
    private var first: LocalDateTime? = null
    private var lastStamp: LocalDateTime? = null
    private var frames = 0L
    private var ended = false
    val hasVideo get() = frames > 0

    init {
        require(until > from && Duration.between(from, until) <= Duration.ofSeconds(MAX_CLIP_SECONDS.toLong()))
    }

    fun offer(
        time: LocalDateTime?,
        key: Boolean,
        next: Format,
        changed: Boolean,
    ): Decision {
        if (ended) return Decision.End
        require(
            next.codec in setOf("video/avc", "video/hevc") &&
                next.width in MIN_EDGE..MAX_EDGE &&
                next.height in MIN_EDGE..MAX_EDGE &&
                next.fps in 1..MAX_FPS,
        )
        if (time != null && time >= until) {
            ended = true
            return Decision.End
        }
        return when {
            format == null && (!key || time == null || time < from) -> Decision.Drop
            else -> {
                update(next, time, changed)
                nextFrame(next.fps)
            }
        }
    }

    private fun update(
        next: Format,
        time: LocalDateTime?,
        changed: Boolean,
    ) {
        val previous = format
        if (previous == null) {
            checkNotNull(time)
            format = next
            first = time
            lastStamp = time
        } else {
            require(previous == next && !changed) { "Archive video configuration changed" }
            if (time !=
                null
            ) {
                require(time >= from && time >= checkNotNull(lastStamp)) { "Archive timestamp moved backwards" }
                lastStamp =
                    time
            }
        }
    }

    private fun nextFrame(fps: Int): Decision {
        val pts = frames * US_PER_SECOND / fps
        val duration = Duration.between(checkNotNull(first), until).toNanos() / NS_PER_US
        if (pts >= duration) {
            ended = true
            return Decision.End
        }
        frames++
        return Decision.Write(pts)
    }
}
