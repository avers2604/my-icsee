package myicsee.app.camera;

import android.annotation.SuppressLint;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.List;
import myicsee.app.camera.OnvifMediaCodec.Direction;

/** A single pointer owns the motor. Never queue a new direction behind a Stop. */
final class PtzTouch implements View.OnTouchListener, View.OnAttachStateChangeListener {
    interface Motor {
        boolean start(Direction direction);
        void release();
        void stop();
        default boolean continuous() { return true; }
        default void step(Direction direction) {}
    }
    private final Motor motor;
    private Button held;
    private int pointer;
    private final Runnable tapEnd = this::release;

    PtzTouch(Motor motor) { this.motor = motor; }

    // Each button has its own accessible click action below.
    @SuppressLint("ClickableViewAccessibility")
    Button install(LinearLayout panel, List<Button> actions) {
        int base = actions.size();
        Button halt = PtzPad.add(panel, actions, d -> {});
        Direction[] order = {Direction.UP, Direction.LEFT, null, Direction.RIGHT, Direction.DOWN};
        for (int i = 0; i < order.length; i++) {
            Direction d = order[i];
            Button button = actions.get(base + i);
            if (button == halt) {
                button.setOnClickListener(v -> {
                    if (held != null) release();
                    else motor.stop();
                });
                continue;
            }
            button.setTag(d);
            button.setOnTouchListener(this);
            button.addOnAttachStateChangeListener(this);
            // TalkBack, keyboard and switches use a bounded tap instead of an indefinite hold.
            button.setOnClickListener(v -> {
                if (!motor.continuous()) motor.step(d);
                else if (begin(button, -1)) button.postDelayed(tapEnd, 240);
            });
        }
        return halt;
    }

    private boolean begin(Button button, int id) {
        if (held != null) { release(); return false; }
        if (!button.isEnabled() || !motor.start((Direction) button.getTag())) return false;
        held = button;
        pointer = id;
        button.setPressed(true);
        button.setSelected(true);
        if (button.getParent() != null) button.getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    // performClick is reserved for accessibility. Firing it after UP would cause a second move.
    @SuppressLint("ClickableViewAccessibility")
    @Override public boolean onTouch(View v, MotionEvent event) {
        if (!motor.continuous()) return false;
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            begin((Button)v, event.getPointerId(0));
        } else if (held == v) {
            int idx = event.findPointerIndex(pointer);
            if (action != MotionEvent.ACTION_MOVE || idx < 0 || event.getPointerCount() != 1
                    || event.getX(idx) < 0 || event.getX(idx) >= v.getWidth()
                    || event.getY(idx) < 0 || event.getY(idx) >= v.getHeight()) release();
        }
        return true;
    }

    void release() {
        if (held == null) return;
        clear();
        motor.release();
    }

    void clear() {
        Button button = held;
        if (button == null) return;
        held = null;
        button.removeCallbacks(tapEnd);
        button.setPressed(false);
        button.setSelected(false);
        if (button.getParent() != null) button.getParent().requestDisallowInterceptTouchEvent(false);
    }

    @Override public void onViewDetachedFromWindow(View v) { if (held == v) release(); }
    @Override public void onViewAttachedToWindow(View v) {}
}
