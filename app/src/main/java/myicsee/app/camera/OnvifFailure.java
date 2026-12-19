package myicsee.app.camera;

import androidx.annotation.StringRes;
import java.io.IOException;
import java.net.*;
import javax.net.ssl.SSLException;
import myicsee.app.R;

/** Only a local string resource crosses the UI boundary. Server text and URLs stay private. */
public final class OnvifFailure extends IOException {
    @StringRes public final int messageRes;

    OnvifFailure(@StringRes int id) { messageRes = id; }

    /** The device explicitly lacks an operation, or omitted a service in a valid response. */
    static final class Unsupported extends IOException {}

    static IOException describe(Exception cause, @StringRes int fallback) {
        if (cause instanceof CameraAccessDenied || cause instanceof DiscoveryFailure ||
                cause instanceof OnvifFailure) return (IOException)cause;
        if (cause instanceof SSLException) return new OnvifFailure(R.string.onvif_tls);
        if (cause instanceof SocketTimeoutException) return new OnvifFailure(R.string.onvif_timeout);
        if (cause instanceof SocketException || cause instanceof SecurityException)
            return new OnvifFailure(R.string.onvif_connect);
        return new OnvifFailure(fallback);
    }
}
