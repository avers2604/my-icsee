package myicsee.core

private const val CARD_MIB = 4
private const val KIBIBYTE = 1024
private const val TOTAL_MIB = 16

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
}
