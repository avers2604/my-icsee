package myicsee.core

private const val MAX_CHANNELS = 64
private const val MAX_CHANNELS_LONG = 64L

/** Reported logical inputs only; no mapping from ONVIF sources to physical lenses. */
object ChannelPolicy {
    private fun component(raw: Any?): Int? =
        when (raw) {
            null -> 0
            is Int -> raw.takeIf { it in 0..MAX_CHANNELS }
            is Long -> raw.takeIf { it in 0L..MAX_CHANNELS_LONG }?.toInt()
            is String -> raw.takeIf { it.matches(Regex("[0-9]{1,2}")) }?.toIntOrNull()?.takeIf { it in 0..MAX_CHANNELS }
            else -> null
        }

    @JvmStatic fun count(
        analog: Any?,
        digital: Any?,
    ): Int? {
        val a = component(analog) ?: return null
        val d = component(digital) ?: return null
        return (a + d).takeIf { it in 1..MAX_CHANNELS }
    }

    @JvmStatic fun permits(
        count: Int?,
        channel: Int,
    ): Boolean = if (count == null) channel == 0 else count in 1..MAX_CHANNELS && channel in 0 until count
}
