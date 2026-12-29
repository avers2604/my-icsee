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
        try (var lease = ObservationAdmission.Companion.getShared().tryObserve(owner.id, owner.host())) {
            assertNotNull(lease);
            assertEquals(owner.host(), lease.getHost());
            for (CameraProfile camera : new CameraProfile[]{owner, other, alias}) {
                try (var events = new CameraEventsDialog(activity, camera, (day, channel, second) -> {})) {
                    events.show();
                    Button background = ReflectionHelpers.getField(events, "backgroundButton");
                    Button archive = ReflectionHelpers.getField(events, "archiveButton");
                    // A second device has its own free slot. An alias cannot take over a live session.
                    assertEquals(camera != alias, background.isEnabled());
                    String label = camera == owner ? activity.getString(R.string.events20_stop_session, lease.getSlot())
                            : activity.getString(camera == alias ? R.string.events20_host_busy : R.string.events_bg_start);
                    assertEquals(label, background.getText().toString());
                    assertTrue(archive.isEnabled());
                    if (camera != other) {
                        try (var handoff = new DvripArchiveDialog(activity, camera)) {
                            handoff.show();
                            var prompt = (android.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
                            assertTrue(prompt.isShowing());
                            assertEquals(activity.getString(R.string.events20_stop_open),
                                prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE).getText().toString());
                            prompt.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick();
                            assertSame(lease, ObservationAdmission.Companion.getShared().owner(owner.id, owner.host()));
                        }
                    }
                }
            }
        } finally {
            controller.pause().stop().destroy();
        }
    }
}
