package myicsee.app.camera;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import myicsee.app.R;

/** Player-only presentation. Never replace a SurfaceView when the controls change. */
final class LiveLayout {
    static final int PAPER = 0xff09121d;
    static final int TEXT = 0xfff2f7fc;
    static final int SUBTLE = 0xffa3b7cb;
    static final int ACCENT = 0xff50dfcc;
    private LiveLayout() {}

    static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    /** Single-stream portrait reserves only the nominal video height, capped on short screens. */
    static final class Body extends LinearLayout {
        private boolean single;

        Body(Context context) { super(context); }

        void single(boolean value) {
            if (value != single) { single = value; requestLayout(); }
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            if (getChildCount() == 2 && getOrientation() == VERTICAL && single
                    && MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
                int height = MeasureSpec.getSize(heightSpec);
                int width = MeasureSpec.getSize(widthSpec);
                boolean full = getChildAt(1).getVisibility() == GONE;
                int video = full ? height : Math.min(Math.round(width * 9f / 16f), height * 2 / 5);
                LayoutParams params = (LayoutParams) getChildAt(0).getLayoutParams();
                params.height = video;
                params.weight = 0;
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    static void status(TextView status) {
        status.setTextSize(12);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setCompoundDrawablePadding(dp(status.getContext(), 6));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setTextColor(SUBTLE);
        String live = status.getContext().getString(R.string.audio_preview_live);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(ACCENT);
        int size = dp(status.getContext(), 7);
        dot.setBounds(0,0,size,size);
        status.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable s) {
                boolean active = live.contentEquals(s);
                status.setTextColor(active ? ACCENT : SUBTLE);
                status.setCompoundDrawablesRelative(active ? dot : null,null,null,null);
            }
        });
    }

    static void quick(Button b, int icon, int title, boolean main) {
        PlayerControls.style(b, 0, title, main);
        Context ctx = b.getContext();
        b.setMinHeight(dp(ctx,76));
        b.setPadding(dp(ctx,3),dp(ctx,10),dp(ctx,3),dp(ctx,10));
        b.setTextSize(12);
        b.setCompoundDrawablePadding(dp(ctx,6));
        b.setCompoundDrawablesRelativeWithIntrinsicBounds(0,icon,0,0);
        if (main) {
            b.setCompoundDrawableTintList(b.getTextColors());
        } else {
            b.setCompoundDrawableTintList(new ColorStateList(
                new int[][]{{android.R.attr.state_selected},{-android.R.attr.state_enabled},{}},
                new int[]{0xff05302f,0xff8595a8,0xff9ad6ed}));
        }
    }

    static void fitLabel(Button button, int fullId, int shortId) {
        String full = button.getContext().getString(fullId);
        String compact = button.getContext().getString(shortId);
        button.setContentDescription(full);
        button.addOnLayoutChangeListener((view, left, top, right, bottom, oldL, oldT, oldR, oldB) -> {
            int room = right - left - button.getCompoundPaddingLeft() - button.getCompoundPaddingRight();
            String label = button.getPaint().measureText(full) <= room ? full : compact;
            if (!label.contentEquals(button.getText())) button.setText(label);
        });
    }

    /** Keep four equally sized touch targets, wrapping pairs on narrow or large-font screens. */
    static final class QuickRow extends LinearLayout {
        QuickRow(Context context) {
            super(context);
            setOrientation(HORIZONTAL);
        }
        QuickRow(Context context, Button pan, Button listen, Button talk, Button light) {
            this(context);
            addPair(pan, listen);
            addPair(talk, light);
        }
        private void addPair(Button a, Button b) {
            LinearLayout pair = new LinearLayout(getContext());
            pair.setOrientation(HORIZONTAL);
            addView(pair, new LayoutParams(0,-2,1));
            pair.addView(a, new LayoutParams(0,-1,1));
            pair.addView(b, new LayoutParams(0,-1,1));
        }
        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            float scale = getResources().getConfiguration().fontScale;
            int width = MeasureSpec.getSize(widthSpec);
            boolean wrap = width < dp(getContext(), 288) * Math.max(1f, scale);
            int orientation = wrap ? VERTICAL : HORIZONTAL;
            if (getOrientation() != orientation) {
                setOrientation(orientation);
                for (int i=0;i<getChildCount();i++) {
                    LayoutParams item = (LayoutParams)getChildAt(i).getLayoutParams();
                    item.width = wrap ? -1 : 0;
                    item.weight = wrap ? 0 : 1;
                }
            }
            super.onMeasure(widthSpec,heightSpec);
        }
    }

    static void panHeading(LinearLayout heading, int label, Runnable back) {
        Context ctx = heading.getContext();
        TextView title = new TextView(ctx);
        title.setText(label);
        title.setTextSize(16);
        title.setTextColor(TEXT);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setPadding(dp(ctx,5),0,dp(ctx,5),0);
        title.setAccessibilityHeading(true);
        heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button exit = new Button(ctx);
        int side = dp(ctx,48);
        heading.addView(exit,new LinearLayout.LayoutParams(side,side));
        PlayerControls.iconButton(exit,R.drawable.ic_close,R.string.nav_back);
        exit.setOnClickListener(v -> back.run());
    }

    static void hint(TextView label) {
        int pad = dp(label.getContext(),8);
        label.setGravity(Gravity.CENTER);
        label.setTextColor(SUBTLE);
        label.setPadding(pad,pad,pad,pad);
        label.setTextSize(14);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }
}
