package myicsee.app.camera;

import java.io.IOException;
import androidx.annotation.StringRes;

/** Localized discovery feedback. Never present socket errors or network identifiers to the UI. */
public final class DiscoveryFailure extends IOException {
    @StringRes public final int messageRes;

    DiscoveryFailure(@StringRes int messageRes) {
        this.messageRes = messageRes;
    }
}
