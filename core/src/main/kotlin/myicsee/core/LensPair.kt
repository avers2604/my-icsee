package myicsee.core

private const val TOKEN_LIMIT = 128

/** Distinct ONVIF video source tokens identify separate advertised sources, not quality profiles. */
object LensPair {
    private val forbidden = Regex("[\\p{C}\\p{Zl}\\p{Zp}]")

    private fun valid(value: String) =
        value.isNotBlank() && value.length <= TOKEN_LIMIT && !forbidden.containsMatchIn(value)

    @JvmStatic fun eligible(
        firstProfile: String,
        firstSource: String,
        secondProfile: String,
        secondSource: String,
    ): Boolean =
        listOf(firstProfile, firstSource, secondProfile, secondSource).all(::valid) &&
            firstProfile != secondProfile &&
            firstSource != secondSource
}
