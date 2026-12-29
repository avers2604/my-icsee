package myicsee.core

private const val CARD_MIB = 4
private const val KIBIBYTE = 1024
private const val TOTAL_MIB = 16
private const val LAN_MIN_MS = 750
private const val LAN_MAX_MS = 2000
private const val LAN_START_MS = 200
private const val LAN_RESUME_MS = 500
private const val VPN_MIN_MS = 1000
private const val VPN_MAX_MS = 5000
private const val VPN_START_MS = 500
private const val VPN_RESUME_MS = 1000

/** Load control targets, not a promise of camera-to-display latency. */
enum class PlaybackBuffer(
    val minMs: Int,
    val maxMs: Int,
    val startMs: Int,
    val resumeMs: Int,
) {
    LOCAL(LAN_MIN_MS, LAN_MAX_MS, LAN_START_MS, LAN_RESUME_MS),
    REMOTE(VPN_MIN_MS, VPN_MAX_MS, VPN_START_MS, VPN_RESUME_MS),
}

/** Target for Media3 sample queues only; not a hard process or decoder memory cap. */
object PlaybackBufferPolicy {
    @JvmStatic fun targetBytes(
        streams: Int,
        card: Boolean,
    ): Int {
        require(streams in 1..2 && (!card || streams == 1))
        val mib = if (card) CARD_MIB else TOTAL_MIB / streams
        return mib * KIBIBYTE * KIBIBYTE
    }

    fun thresholds(remote: Boolean) = if (remote) PlaybackBuffer.REMOTE else PlaybackBuffer.LOCAL

    // In low latency mode a decoder may have to stay awake. Avoid that cost on multi-view and cards.
    fun lowLatency(
        streams: Int,
        card: Boolean,
        remote: Boolean,
        powerSave: Boolean,
    ) = streams == 1 && !card && !remote && !powerSave
}
