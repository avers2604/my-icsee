package myicsee.core

private const val MAX_EDGE = 8192
private const val TOKEN_LIMIT = 128

/** Only named profiles for the same confirmed ONVIF video source are quality choices. */
object QualityProfiles {
    private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")

    private fun valid(value: String) =
        value.isNotBlank() && value.length <= TOKEN_LIMIT && !forbidden.containsMatchIn(value)

    @JvmStatic fun eligible(
        anchorSource: String,
        source: String,
        token: String,
        codec: String,
        size: FrameSize,
    ): Boolean =
        valid(anchorSource) &&
            valid(source) &&
            anchorSource == source &&
            valid(token) &&
            codec in setOf("H264", "H265") &&
            size.width in 1..MAX_EDGE &&
            size.height in 1..MAX_EDGE
}
