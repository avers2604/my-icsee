package myicsee.app.camera;

import android.app.Activity;
import android.content.Context;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import kotlin.Unit;
import myicsee.app.R;
import myicsee.core.ObservationAdmission;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35})
public class ControlAccessAndroidTest {
    private static CameraProfile camera(String host) {
        return CameraProfile.of(CameraProfile.newId(), "Test", "rtsp://" + host + "/live", "viewer", "example");
    }

    @Test public void resetClearsModeAndRestoresViewingLoginWithoutSavingAgain() {
        Context context = RuntimeEnvironment.getApplication();
        CameraProfile camera = camera("192.168.10.13");
        ControlFields fields = new ControlFields(context, camera, "operator", "example2");
        CheckBox compatible = new CheckBox(context);
        compatible.setChecked(true);
        fields.onReset(() -> {
            compatible.setChecked(false);
            return Unit.INSTANCE;
        });
        fields.getChildAt(0).performClick();
        LinearLayout details = (LinearLayout) fields.getChildAt(1);
        ((CheckBox) details.getChildAt(2)).setChecked(true);
        assertTrue(fields.remember());
        assertTrue(details.getChildAt(3).performClick());
        assertFalse(compatible.isChecked());
        assertFalse(fields.remember());
        assertEquals(camera.user, fields.user());
        assertEquals(camera.password, fields.password());
    }

    @Test public void backgroundOwnerIsTheOnlyCameraWithAStopButton() {
        var controller = Robolectric.buildActivity(Activity.class).setup();
        Activity activity = controller.get();
        CameraProfile owner = camera("192.168.10.13");
        CameraProfile other = camera("192.168.10.14");
        CameraProfile alias = camera("192.168.10.13");
        try (var lease = ObservationAdmission.Companion.getShared().tryObserve(owner.id)) {
            assertNotNull(lease);
            lease.bindHost(owner.host());
            for (CameraProfile camera : new CameraProfile[]{owner, other, alias}) {
                try (var events = new CameraEventsDialog(activity, camera, (day, channel) -> {})) {
                    events.show();
                    Button background = ReflectionHelpers.getField(events, "backgroundButton");
                    Button archive = ReflectionHelpers.getField(events, "archiveButton");
                    assertEquals(camera == owner, background.isEnabled());
                    int label = camera == owner ? R.string.events_bg_stop : R.string.events_bg_other;
                    assertEquals(activity.getString(label), background.getText().toString());
                    assertEquals(camera == other, archive.isEnabled());
                }
            }
        } finally {
            controller.pause().stop().destroy();
        }
    }
}
