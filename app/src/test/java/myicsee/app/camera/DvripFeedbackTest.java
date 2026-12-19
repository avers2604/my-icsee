package myicsee.app.camera;

import java.util.Arrays;

import myicsee.app.R;
import myicsee.core.DvripAttemptGuard;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class DvripFeedbackTest {
    private long clock;
    private final DvripAttemptGuard guard = new DvripAttemptGuard(() -> clock);

    private String message() {
        return DvripFeedback.describe((id, args) -> id + Arrays.toString(args), guard.status("camera"));
    }

    @Test public void activeAndNetworkFailureHaveDifferentFeedback() {
        assertNull(message());
        guard.begin("camera");
        assertEquals(R.string.dvrip_session_active + "[]", message());
        guard.finish("camera", null);
        assertEquals(R.string.dvrip_login_incomplete + "[10]", message());
        clock = 9_999;
        assertEquals(R.string.dvrip_login_incomplete + "[1]", message());
        clock = 10_000;
        assertNull(message());
    }

    @Test public void denialShowsCameraCodeAndLiveRemainingSeconds() {
        guard.begin("camera");
        guard.finish("camera", 203);
        assertEquals(R.string.dvrip_login_refused + "[203, 300]", message());
        clock = 299_350;
        assertEquals(R.string.dvrip_login_refused + "[203, 1]", message());
        clock = 300_000;
        assertNull(message());
        guard.begin("camera");
        guard.finish("camera", 205);
        assertEquals(R.string.dvrip_login_locked + "[205, 300]", message());
    }
}
