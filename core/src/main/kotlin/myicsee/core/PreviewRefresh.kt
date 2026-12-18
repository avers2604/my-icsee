package myicsee.core

private const val LONG_SECONDS = 120
private const val MILLIS_PER_SECOND = 1000L
private const val NORMAL_SECONDS = 60
private const val SHORT_SECONDS = 30

/** Opt-in, single visible target. No refresh during a request, modal operation or background. */
object PreviewRefresh {
    fun interval(seconds: Int): Int =
        if (seconds in
            setOf(SHORT_SECONDS, NORMAL_SECONDS, LONG_SECONDS)
        ) {
            seconds
        } else {
            NORMAL_SECONDS
        }

    fun delayMillis(seconds: Int): Long = interval(seconds) * MILLIS_PER_SECOND

    fun canRefresh(
        allowed: Boolean,
        cameraTab: Boolean,
        visible: Boolean,
        busy: Boolean,
        requestActive: Boolean,
    ): Boolean = allowed && cameraTab && visible && !busy && !requestActive
}
