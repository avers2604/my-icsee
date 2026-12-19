package myicsee.app.camera;

import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.List;
import java.time.Duration;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import myicsee.app.camera.OnvifMediaCodec.Direction;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34, 35}, qualifiers = "ru-rRU-w320dp-h640dp-normal-long-night-xhdpi")
public class LivePadAndroidTest {
    private final List<String> events = new ArrayList<>();
    private final List<Button> actions = new ArrayList<>();
    private final PtzTouch touch = new PtzTouch(new PtzTouch.Motor() {
        public boolean start(Direction direction) { events.add(direction.name()); return true; }
        public void release() { events.add("UP_EVENT"); }
        public void stop() { events.add("STOP"); }
        public boolean continuous() { return live; }
        public void step(Direction direction) { events.add("STEP"); }
    });
    private boolean live = true;
    private Button up, halt, right;
    private LinearLayout panel;

    @Before public void setup() {
        panel = new LinearLayout(RuntimeEnvironment.getApplication());
        panel.setOrientation(LinearLayout.VERTICAL);
        halt = touch.install(panel, actions);
        panel.measure(View.MeasureSpec.makeMeasureSpec(540, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        panel.layout(0, 0, panel.getMeasuredWidth(), panel.getMeasuredHeight());
        up = actions.get(0);
        right = actions.get(3);
    }

    private void send(Button button, int action, int x) {
        MotionEvent e = MotionEvent.obtain(0, 10, action, x, 12, 0);
        try { assertTrue(button.dispatchTouchEvent(e)); } finally { e.recycle(); }
    }

    @Test public void downStartsImmediatelyAndUpNeverClicksAgain() {
        send(up, MotionEvent.ACTION_DOWN, 14);
        assertEquals(List.of("UP"),events);
        assertTrue(up.isSelected() && up.isPressed());
        send(up, MotionEvent.ACTION_MOVE, 25);
        assertEquals(1,events.size());
        send(up, MotionEvent.ACTION_UP, 25);
        assertEquals(List.of("UP","UP_EVENT"),events);
        assertFalse(up.isSelected() || up.isPressed());
    }

    @Test public void leavingBoundsCancelFocusLossAndDetachAreTerminal() {
        send(right, MotionEvent.ACTION_DOWN, 12);
        send(right, MotionEvent.ACTION_MOVE, -1);
        send(right, MotionEvent.ACTION_MOVE, 15);
        send(right, MotionEvent.ACTION_UP, 15);
        send(up, MotionEvent.ACTION_DOWN, 10);
        send(up, MotionEvent.ACTION_CANCEL, 10);
        send(up, MotionEvent.ACTION_DOWN, 10);
        touch.release();
        send(up, MotionEvent.ACTION_UP, 12);
        send(right, MotionEvent.ACTION_DOWN, 12);
        touch.onViewDetachedFromWindow(right);
        assertEquals(List.of("RIGHT","UP_EVENT","UP","UP_EVENT","UP","UP_EVENT","RIGHT","UP_EVENT"),events);
    }

    @Test public void secondTouchAndStopNeverEnqueueAnotherDirection() {
        send(up, MotionEvent.ACTION_DOWN, 12);
        send(right, MotionEvent.ACTION_DOWN, 13);
        send(right, MotionEvent.ACTION_UP, 13);
        send(up, MotionEvent.ACTION_UP, 12);
        send(right, MotionEvent.ACTION_DOWN, 14);
        halt.performClick();
        send(right, MotionEvent.ACTION_UP, 14);
        assertEquals(List.of("UP","UP_EVENT","RIGHT","UP_EVENT"),events);
        halt.performClick();
        assertEquals("STOP",events.get(4));
    }

    @Test public void accessibilityTapIsBoundedAndOldTimerCannotStopANewGesture() {
        // Use an attached view so postDelayed is handled on the real main queue.
        var controller = org.robolectric.Robolectric.buildActivity(android.app.Activity.class).setup();
        controller.get().setContentView(panel);
        up.performClick();
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(260));
        assertEquals(List.of("UP","UP_EVENT"),events);
        right.performClick();
        touch.release();
        send(up, MotionEvent.ACTION_DOWN, 12);
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(270));
        assertTrue(up.isPressed());
        touch.release();
        assertEquals(List.of("UP","UP_EVENT","RIGHT","UP_EVENT","UP","UP_EVENT"),events);
        controller.pause().stop().destroy();
    }

    @Test public void relativeStepIsStillOnePerClick() {
        live = false;
        up.performClick();
        assertEquals(List.of("STEP"),events);
    }
}
