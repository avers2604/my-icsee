package myicsee.app.camera

import androidx.annotation.StringRes
import myicsee.app.R
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/** Only a local string resource crosses the UI boundary. Server text and URLs stay private. */
class OnvifFailure internal constructor(
    @JvmField @StringRes val messageRes: Int,
) : IOException() {
    /** A valid response omitted a service, or the operation is explicitly unsupported. */
    class Unsupported : IOException()

    companion object {
        @JvmStatic
        fun describe(
            cause: Exception,
            @StringRes fallback: Int,
        ): IOException =
            when (cause) {
                is CameraAccessDenied -> cause
                is DiscoveryFailure -> cause
                is OnvifFailure -> cause
                is SSLException -> OnvifFailure(R.string.onvif_tls)
                is SocketTimeoutException -> OnvifFailure(R.string.onvif_timeout)
                is SocketException, is SecurityException -> OnvifFailure(R.string.onvif_connect)
                else -> OnvifFailure(fallback)
            }
    }
}
