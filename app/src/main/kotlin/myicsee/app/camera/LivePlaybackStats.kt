package myicsee.app.camera

import android.content.Context
import android.media.MediaFormat
import android.os.BatteryManager
import myicsee.app.R
import myicsee.core.LivePhase
import myicsee.core.VideoSessionMetrics

private const val PERCENT_MAX = 100
private const val SECOND_MS = 1000

/** Only codec configuration that was accepted, never inferred from the saved camera profile. */
internal data class LiveDecoder(
    val mime: String,
    val hardware: Boolean,
    val software: Boolean,
    val lowLatencyRequested: Boolean,
) {
    fun label(context: Context): String {
        val codec = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC) "H.265" else "H.264"
        val kind =
            when {
                software -> R.string.live_decoder_software
                hardware -> R.string.live_decoder_hardware
                else -> R.string.camera_dvrip_unknown
            }
        return context.getString(R.string.live_decoder_label, codec, context.getString(kind))
    }
}

/** One instance per open. Only the decoder result is published from the playback thread. */
internal class LivePlaybackStats
    @JvmOverloads
    constructor(
        private val startedMs: Long,
        private val startCharge: Int?,
        val compatible: Boolean = false,
    ) {
        private val session = VideoSessionMetrics(startedMs)
        val replay = EncodedReplay()
        private var stalls = 0
        var continued = false

        @Volatile
        var decoder: LiveDecoder? = null

        fun firstFrame(nowMs: Long) = session.firstFrame(nowMs)

        fun buffering() {
            val before = session.snapshot()
            if (before.firstFrameMs != null && before.phase != LivePhase.BUFFERING) stalls++
            session.buffering()
        }

        fun ready() = session.ready()

        fun snapshot(
            nowMs: Long,
            bufferedMs: Long,
            charge: Int?,
        ) = LivePlaybackReport(
            decoder,
            session.snapshot().firstFrameMs,
            stalls,
            bufferedMs.coerceAtLeast(0),
            (nowMs - startedMs).coerceAtLeast(0) / SECOND_MS,
            startCharge,
            charge,
            continued = continued,
        )
    }

internal data class LivePlaybackReport(
    val decoder: LiveDecoder?,
    val firstFrameMs: Long?,
    val stalls: Int,
    val bufferedMs: Long,
    val durationSeconds: Long,
    val startCharge: Int?,
    val currentCharge: Int?,
    val finished: Boolean = false,
    val continued: Boolean = false,
) {
    fun describe(context: Context): String =
        buildList {
            add(context.getString(R.string.live_video_stats))
            decoder?.let { add(it.label(context)) }
            if (continued) add(context.getString(R.string.stream28_continued))
            if (streamHot(context)) add(context.getString(R.string.stream28_hot))
            if (decoder?.lowLatencyRequested == true) add(context.getString(R.string.live_decoder_low_latency))
            add(
                if (firstFrameMs == null) {
                    context.getString(if (finished) R.string.live_no_frame else R.string.live_waiting_frame)
                } else {
                    context.getString(R.string.live_first_frame, firstFrameMs)
                },
            )
            add(context.getString(R.string.live_buffer_stats, bufferedMs, stalls))
            if (startCharge != null && currentCharge != null) {
                add(context.getString(R.string.live_device_charge, durationSeconds, startCharge, currentCharge))
            }
        }.joinToString("\n")
}

/** Two readings for the whole phone. No broadcasts, polling, or attribution to one application. */
internal fun phoneCharge(context: Context): Int? =
    runCatching {
        context
            .getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            ?.takeIf { it in 0..PERCENT_MAX }
    }.getOrNull()
