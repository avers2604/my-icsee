package myicsee.core

/** Distinct ONVIF video source tokens identify separate advertised sources, not quality profiles. */
object LensPair {
    private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")
    private fun valid(value: String) = value.isNotBlank() && value.length <= 128 && !forbidden.containsMatchIn(value)
    @JvmStatic fun eligible(firstProfile: String, firstSource: String, secondProfile: String, secondSource: String): Boolean =
        listOf(firstProfile, firstSource, secondProfile, secondSource).all(::valid) &&
            firstProfile != secondProfile && firstSource != secondSource
}
