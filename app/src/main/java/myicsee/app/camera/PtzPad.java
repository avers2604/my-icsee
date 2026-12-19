package myicsee.app.camera;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.List;
import myicsee.app.R;
import static myicsee.app.camera.OnvifMediaCodec.Direction;

/** A finite step per tap. Rows have intrinsic height even inside an unbounded scroll container. */
final class PtzPad {
    interface Action { void press(Direction direction); }
    private PtzPad() {}

    static void add(LinearLayout panel, List<Button> actions, Action action) {
        row(panel, actions, action, null, Direction.UP, null);
        row(panel, actions, action, Direction.LEFT, null, Direction.RIGHT);
        row(panel, actions, action, null, Direction.DOWN, null);
    }

    private static void row(LinearLayout parent, List<Button> actions, Action action, Direction... cells) {
        Context context = parent.getContext();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        row.setGravity(Gravity.CENTER);
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < cells.length; i++) {
            Direction d = cells[i];
            LinearLayout.LayoutParams item = new LinearLayout.LayoutParams(0, -2, 1);
            if (d == null && i != 1) {
                row.addView(new Space(context), new LinearLayout.LayoutParams(0, 0, 1));
                continue;
            }
            Button button = new Button(context);
            row.addView(button, item);
            PlayerControls.style(button, 0, 0, d == null);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setMinHeight(Math.round(52*context.getResources().getDisplayMetrics().density));
            button.setPadding(0, 0, 0, 0);
            if (d == null) {
                button.setText(R.string.ptz_halt);
                button.setContentDescription(context.getString(R.string.camera_ptz_stop));
            } else {
                button.setText(switch (d) {case LEFT -> "←"; case RIGHT -> "→"; case UP -> "↑"; case DOWN -> "↓";});
                button.setTextSize(26);
                button.setTypeface(Typeface.DEFAULT_BOLD);
                button.setContentDescription(context.getString(switch (d) {
                    case LEFT -> R.string.ptz_left;
                    case RIGHT -> R.string.ptz_right;
                    case UP -> R.string.ptz_up;
                    case DOWN -> R.string.ptz_down;
                }));
            }
            actions.add(button);
            button.setOnClickListener(v -> action.press(d));
        }
    }
}
