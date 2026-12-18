package myicsee.core

private const val DEFAULT_INTERVAL_SECONDS = 60

/** Non-sensitive preferences only. A saved interval never enables automatic preview. */
data class AppearanceSettings(
    val theme: HomeTheme = HomeTheme.SYSTEM,
    val refreshSeconds: Int = 60,
) {
    init {
        require(PreviewRefresh.interval(refreshSeconds) == refreshSeconds)
    }

    companion object {
        fun fromRaw(
            theme: Any?,
            refresh: Any?,
        ) = AppearanceSettings(
            HomePolicy.theme(theme as? String),
            PreviewRefresh.interval(refresh as? Int ?: DEFAULT_INTERVAL_SECONDS),
        )
    }
}
