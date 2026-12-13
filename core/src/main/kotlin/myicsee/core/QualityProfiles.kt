package myicsee.core

/** Only named profiles for the same confirmed ONVIF video source are quality choices. */
object QualityProfiles {
    private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
    private fun valid(value: String) = value.isNotBlank() && value.length <= 128 && !forbidden.containsMatchIn(value)
    @JvmStatic fun eligible(anchorSource: String, source: String, token: String, codec: String, width: Int, height: Int): Boolean =
        valid(anchorSource) && valid(source) && anchorSource == source && valid(token) &&
            codec in setOf("H264", "H265") && width in 1..8192 && height in 1..8192
}
