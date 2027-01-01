package myicsee.app.camera
import kotlinx.coroutines.CancellationException
import myicsee.app.R
import java.io.IOException

private const val LOCKED_CODE = 205

internal class ControlReviewRequired(val unreadable: Boolean = false) : IOException("Review camera control login")

/** Normalize the Java camera stack's checked exceptions at its boundary.
 * Preserve cancellation and fatal errors. Never expose raw transport messages in the UI.
 */
internal inline fun <T> cameraRequest(request: () -> T): T =
    runCatching(request).getOrElse { failure ->
        val mapped =
            when (failure) {
                is CancellationException, is IOException -> failure
                is Exception -> IOException("Camera request failed", failure)
                else -> failure
            }
        throw mapped
    }

internal fun cameraError(
    error: IOException,
    fallback: Int,
): Int =
    when (error) {
        is ControlReviewRequired -> if (error.unreadable) R.string.control30_unreadable else R.string.control30_review
        is DvripLightingClient.Cooldown -> R.string.dvrip_cooldown
        is DvripLightingClient.LoginDenied ->
            if (error.code ==
                LOCKED_CODE
            ) {
                R.string.dvrip_locked
            } else {
                R.string.dvrip_denied
            }
        is DvripLightingClient.ChannelUnavailable -> R.string.channels_changed
        else -> fallback
    }
