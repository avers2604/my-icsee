package myicsee.app.camera;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.util.List;
import myicsee.app.R;
import static myicsee.app.camera.OnvifMediaCodec.Direction;

/** A physical compass, also in RTL. Five independent hit targets and accessibility nodes. */
final class PtzPad {
    interface Action { void press(Direction direction); }
    private PtzPad() {}

    static Button add(LinearLayout panel, List<Button> actions, Action action) {
        Context c = panel.getContext();
        int diameter = LiveLayout.dp(c, 196);
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(diameter,diameter);
        slot.gravity = Gravity.CENTER_HORIZONTAL;
        slot.setMargins(0,LiveLayout.dp(c,4),0,LiveLayout.dp(c,4));
        FrameLayout ring = new FrameLayout(c);
        ring.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        ring.setBackground(c.getDrawable(R.drawable.ptz_dial));
        panel.addView(ring,slot);
        addKey(ring,actions,action,Direction.UP,Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        addKey(ring,actions,action,Direction.LEFT,Gravity.START | Gravity.CENTER_VERTICAL);
        Button stop = addKey(ring,actions,action,null,Gravity.CENTER);
        addKey(ring,actions,action,Direction.RIGHT,Gravity.END | Gravity.CENTER_VERTICAL);
        addKey(ring,actions,action,Direction.DOWN,Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        return stop;
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable face = new GradientDrawable();
        face.setShape(GradientDrawable.OVAL);
        face.setColor(color);
        return face;
    }

    private static Button addKey(FrameLayout ring, List<Button> actions, Action action, Direction dir, int gravity) {
        Context c = ring.getContext();
        int side = LiveLayout.dp(c, dir == null ? 64 : 56);
        int edge = LiveLayout.dp(c, 4);
        FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(side,side,gravity);
        position.setMargins(edge,edge,edge,edge);
        Button button = dir == null ? new Button(c) : new Arrow(c,dir);
        ring.addView(button,position);
        button.setPadding(0,0,0,0);
        button.setStateListAnimator(null);
        button.setAllCaps(false);
        button.setMinWidth(0);
        button.setMinHeight(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(0);
        button.setBackgroundTintList(null);
        button.setGravity(Gravity.CENTER);
        if (dir == null) {
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4433474c),circle(0xff66e6c6),null));
            button.setTextColor(new ColorStateList(new int[][]{{android.R.attr.state_enabled},{}},
                    new int[]{0xff042d28,0xff37565a}));
            button.setTypeface(Typeface.DEFAULT_BOLD);
            button.setText(R.string.ptz_halt);
            button.setMaxLines(1);
            button.setLetterSpacing(0);
            button.setTextSize(15);
            // Keep the label visible on the first frame and at large system font sizes.
            float textWidth = button.getPaint().measureText(button.getText().toString());
            int space = side - LiveLayout.dp(c, 12);
            if (textWidth > space) {
                button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, button.getTextSize() * space / textWidth);
            }
            button.setContentDescription(c.getString(R.string.camera_ptz_stop));
        } else {
            StateListDrawable faces = new StateListDrawable();
            faces.addState(new int[]{android.R.attr.state_selected},circle(LiveLayout.ACCENT));
            faces.addState(new int[]{android.R.attr.state_focused},circle(0xff2a4862));
            faces.addState(new int[0],circle(0x00000000));
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4450dfcc),faces,circle(0xffffffff)));
            button.setContentDescription(c.getString(switch(dir) {
                case LEFT -> R.string.ptz_left;
                case RIGHT -> R.string.ptz_right;
                case UP -> R.string.ptz_up;
                case DOWN -> R.string.ptz_down;
            }));
        }
        actions.add(button);
        button.setOnClickListener(v -> action.press(dir));
        return button;
    }

    @SuppressWarnings("ViewConstructor")
    private static final class Arrow extends Button {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path chevron = new Path();
        private final float rotation;
        Arrow(Context c, Direction dir) {
            super(c);
            rotation = switch(dir) {case UP -> 0; case RIGHT -> 90; case DOWN -> 180; case LEFT -> 270;};
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            stroke.setStrokeWidth(2.6f * getResources().getDisplayMetrics().density);
            int r = LiveLayout.dp(c,8);
            chevron.moveTo(-r,r/2f);
            chevron.lineTo(0,-r/2f);
            chevron.lineTo(r,r/2f);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            stroke.setColor(!isEnabled() ? 0xff778b9d : isSelected() ? 0xff05302f : 0xffe6f4ff);
            int checkpoint = canvas.save();
            canvas.translate(getWidth()/2f,getHeight()/2f);
            canvas.rotate(rotation);
            canvas.drawPath(chevron,stroke);
            canvas.restoreToCount(checkpoint);
        }
    }
}
