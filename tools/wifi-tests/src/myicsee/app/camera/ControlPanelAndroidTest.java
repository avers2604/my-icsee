package myicsee.app.camera;

import android.content.Context;
import android.view.View;
import android.widget.*;
import java.util.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static myicsee.app.camera.OnvifMediaCodec.Direction;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35}, qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
public class ControlPanelAndroidTest {
    @Test public void ptzPadFitsNarrowPanelAndDispatchesOneCommandPerTap() {
        Context context = RuntimeEnvironment.getApplication();
        int dp = Math.round(context.getResources().getDisplayMetrics().density);
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        List<Button> actions = new ArrayList<>();
        List<Direction> pressed = new ArrayList<>();
        PtzPad.add(form, actions, pressed::add);
        form.measure(View.MeasureSpec.makeMeasureSpec(dp * 276, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        form.layout(0, 0, form.getMeasuredWidth(), form.getMeasuredHeight());
        assertEquals(5, actions.size());
        Button stop = actions.get(2);
        assertEquals(context.getString(myicsee.app.R.string.ptz_halt),stop.getText().toString());
        assertEquals(1,stop.getLineCount());
        assertTrue(stop.getPaint().measureText(stop.getText().toString()) < stop.getWidth());
        assertEquals(0xff042d28, stop.getCurrentTextColor());
        android.graphics.drawable.RippleDrawable ripple = (android.graphics.drawable.RippleDrawable) stop.getBackground();
        android.graphics.drawable.GradientDrawable face = (android.graphics.drawable.GradientDrawable) ripple.getDrawable(0);
        assertEquals(0xff66e6c6, face.getColor().getDefaultColor());
        stop.setEnabled(false);
        assertEquals(0xff37565a, stop.getCurrentTextColor());
        stop.setEnabled(true);
        assertTrue(form.getHeight() >= dp * 144 && form.getHeight() <= dp * 210);
        for (Button button : actions) {
            assertTrue(button.getWidth() >= dp * 48 && button.getHeight() >= dp * 48);
            assertNotNull(button.getContentDescription());
            assertTrue(button.performClick());
        }
        assertEquals(Arrays.asList(Direction.UP, Direction.LEFT, null, Direction.RIGHT, Direction.DOWN), pressed);
    }

    @Test public void guestReadyWithoutShowingPasswordAndPasswordOnlyRejected() {
        Context context = RuntimeEnvironment.getApplication();
        CameraProfile camera = CameraProfile.of(CameraProfile.newId(),"Test","rtsp://192.168.8.23:554/1","","");
        ControlFields fields = new ControlFields(context,camera,camera);
        assertEquals(View.GONE,fields.getChildAt(1).getVisibility());
        assertTrue(fields.ready());
        assertFalse(fields.remember());
        fields.getChildAt(0).performClick();
        LinearLayout details = (LinearLayout) fields.getChildAt(1);
        assertEquals(View.VISIBLE,details.getVisibility());
        ((EditText)details.getChildAt(1)).setText("test");
        EditText password = (EditText)details.getChildAt(1);
        assertEquals("••••",password.getTransformationMethod().getTransformation(password.getText(),password).toString());
        assertFalse(fields.ready());
        ((EditText)details.getChildAt(0)).setText("viewer");
        assertTrue(fields.ready());
        fields.clear();
        assertTrue(fields.user().isEmpty() && fields.password().isEmpty());
    }

    private static android.app.AlertDialog captureAllowed() {
        android.app.AlertDialog dialog=(android.app.AlertDialog)org.robolectric.shadows.ShadowDialog.getLatestDialog();
        assertTrue(dialog.isShowing());
        assertEquals(0,dialog.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE);
        return dialog;
    }

    private static Button panelButton(LinearLayout panel, int label) {
        String text = panel.getContext().getString(label);
        for (int i = 0; i < panel.getChildCount(); i++) {
            View child = panel.getChildAt(i);
            if (child instanceof Button && text.contentEquals(((Button)child).getText())) {
                return (Button)child;
            }
        }
        return null;
    }

    @Test public void cameraDialogsAndRtspPtzConsentAllowScreenshots() {
        var controller=org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup();
        android.app.Activity host=controller.get();
        CameraProfile camera=CameraProfile.of(CameraProfile.newId(),"Test","rtsp://192.168.8.23:554/1","","");
        try (DvripLightingDialog light=new DvripLightingDialog(host,camera);
             DvripArchiveDialog archive=new DvripArchiveDialog(host,camera);
             CameraDiagnosticsDialog diagnostics=new CameraDiagnosticsDialog(host,camera);
             CameraEventsDialog events=new CameraEventsDialog(host,camera,(day,channel,second)->{})) {
            light.show(); captureAllowed().dismiss();
            archive.show(); captureAllowed().dismiss();
            diagnostics.show(); captureAllowed().dismiss();
            events.show(); captureAllowed().dismiss();
        }
        ScrollView scroll=new ScrollView(host);
        LinearLayout previous=new LinearLayout(host);
        scroll.addView(previous);
        host.setContentView(scroll);
        try (CameraPtzDialog pad=new CameraPtzDialog(host,camera,scroll,previous,()->{},true)) {
            pad.show();
            LinearLayout panel=(LinearLayout)scroll.getChildAt(0);
            Button choose = panelButton(panel, myicsee.app.R.string.ptz_xm);
            assertNotNull(choose);
            assertTrue(choose.performClick());
            captureAllowed().getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
            Button axes = panelButton(panel, myicsee.app.R.string.ptz20_axes);
            assertNotNull(axes);
            assertFalse(axes.isEnabled());
            FrameLayout directions = null;
            for (int i = 0; i < panel.getChildCount(); i++) {
                if (panel.getChildAt(i) instanceof FrameLayout) {
                    assertNull(directions);
                    directions = (FrameLayout)panel.getChildAt(i);
                }
            }
            assertNotNull(directions);
            assertEquals(5, directions.getChildCount());
            Button retry = panelButton(panel, myicsee.app.R.string.ptz_xm_show);
            int visibility = retry == null ? View.VISIBLE : View.GONE;
            assertEquals(visibility, directions.getVisibility());
            assertEquals(visibility, axes.getVisibility());
            assertEquals(0,host.getWindow().getAttributes().flags & android.view.WindowManager.LayoutParams.FLAG_SECURE);
        }
        assertSame(previous,scroll.getChildAt(0));
        controller.pause().stop().destroy();
    }
}
