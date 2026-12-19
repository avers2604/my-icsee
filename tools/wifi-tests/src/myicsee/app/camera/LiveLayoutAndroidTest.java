package myicsee.app.camera;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import myicsee.app.R;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34,35}, qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
public class LiveLayoutAndroidTest {
    private final Context c = RuntimeEnvironment.getApplication();
    private int dp(int d) { return LiveLayout.dp(c,d); }

    private void measure(View v,int width,int height) {
        v.measure(View.MeasureSpec.makeMeasureSpec(dp(width),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(height),height==0?View.MeasureSpec.UNSPECIFIED:View.MeasureSpec.EXACTLY));
        v.layout(0,0,v.getMeasuredWidth(),v.getMeasuredHeight());
    }

    @Test public void wideAndNarrowQuickActionsHaveReadableTapTargets() {
        Button pan=new Button(c), audio=new Button(c), talk=new Button(c), light=new Button(c);
        LiveLayout.QuickRow bar = new LiveLayout.QuickRow(c,pan,audio,talk,light);
        LiveLayout.quick(pan,R.drawable.ic_ptz,R.string.player_ptz,true);
        LiveLayout.quick(audio,R.drawable.ic_audio,R.string.quick_listen,false);
        LiveLayout.quick(talk,R.drawable.ic_mic,R.string.quick_talk,false);
        LiveLayout.quick(light,R.drawable.ic_bulb,R.string.quick_light,false);
        for (int width:new int[]{336,220,296}) {
            measure(bar,width,0);
            assertEquals(width==220?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL,bar.getOrientation());
            for (Button b:new Button[]{pan,audio,talk,light}) {
                assertTrue(b.getWidth()>=dp(48));
                assertTrue(b.getHeight()>=dp(72));
                assertNotNull(b.getCompoundDrawables()[1]);
                assertTrue(b.getLineCount()>0 && b.getLineCount()<=2);
            }
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test public void diagnosticsLabelUsesAvailableWidthAndKeepsAccessibleName() {
        Button b = new Button(c);
        b.setLayoutParams(new LinearLayout.LayoutParams(-1,-2));
        PlayerControls.tile(b,R.drawable.ic_settings,R.string.player_settings);
        LiveLayout.fitLabel(b,R.string.player_settings,R.string.player_diagnostics_short);
        measure(b,70,0);
        assertEquals(c.getString(R.string.player_diagnostics_short),b.getText().toString());
        assertEquals(c.getString(R.string.player_settings),b.getContentDescription());
        measure(b,280,0);
        assertEquals(b.getContentDescription(),b.getText().toString());
    }

    @Test public void onlyRenderedVideoShowsLiveDot() {
        TextView status=new TextView(c);
        LiveLayout.status(status);
        status.setText(R.string.camera_preview_connecting);
        assertNull(status.getCompoundDrawablesRelative()[0]);
        status.setText(R.string.audio_preview_live);
        assertNotNull(status.getCompoundDrawablesRelative()[0]);
        status.setText(R.string.camera_preview_failed);
        assertNull(status.getCompoundDrawablesRelative()[0]);
        assertFalse(status.getCurrentTextColor()==LiveLayout.ACCENT);
    }

    @Test public void portraitAndFullscreenReuseTheVideoContainer() {
        LiveLayout.Body body=new LiveLayout.Body(c);
        body.setOrientation(LinearLayout.VERTICAL);
        View grid = new View(c), controls=new View(c);
        body.addView(grid,new LinearLayout.LayoutParams(-1,0,2));
        body.addView(controls,new LinearLayout.LayoutParams(-1,0,3));
        body.single(true);
        measure(body,320,640);
        assertEquals(dp(180),grid.getHeight());
        assertEquals(dp(460),controls.getHeight());
        controls.setVisibility(View.GONE);
        measure(body,320,640);
        assertEquals(dp(640),grid.getHeight());
        controls.setVisibility(View.VISIBLE);
        measure(body,320,300);
        assertEquals(dp(120),grid.getHeight());
        assertEquals(dp(180),controls.getHeight());
        assertSame(grid,body.getChildAt(0));
    }
}
