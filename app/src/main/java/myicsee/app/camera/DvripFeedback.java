package myicsee.app.camera;

import android.app.AlertDialog;
import android.content.Context;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import myicsee.app.R;
import myicsee.core.DvripAttemptGuard;

/** Read-only feedback. Refreshing a label never repeats a login or a camera command. */
final class DvripFeedback {
    private static final long REFRESH_MS = 1000L;
    private static final int LOCKED = 205;

    private DvripFeedback() {}

    static String status(Context context, String host) {
        return describe(context::getString, DvripLightingClient.loginStatus(host));
    }

    interface Strings {
        String getString(int resource, Object... args);
    }

    static String describe(Strings strings, DvripAttemptGuard.Status result) {
        switch (result.getState()) {
            case READY:
                return null;
            case ACTIVE:
                return strings.getString(R.string.dvrip_session_active);
            case NETWORK_ERROR:
                return strings.getString(R.string.dvrip_login_incomplete, result.getRemainingSeconds());
            case DENIED:
                Integer code = result.getCode();
                if (code == null) return strings.getString(R.string.dvrip_denied);
                return strings.getString(code == LOCKED ? R.string.dvrip_login_locked : R.string.dvrip_login_refused,
                        code, result.getRemainingSeconds());
            case CAPACITY:
                return strings.getString(R.string.dvrip_session_capacity);
            default:
                throw new IllegalStateException("Unknown DVRIP login state");
        }
    }

    /** Keep editable credentials and the selected date available while waiting. */
    static void form(LinearLayout form, String host, View... actions) {
        TextView hint = new TextView(form.getContext());
        if (watch(hint, host, actions)) form.addView(hint, 0);
    }

    static void failure(AlertDialog dialog, String host) {
        if (dialog == null) return;
        TextView message = dialog.findViewById(android.R.id.message);
        if (message != null) watch(message, host);
    }

    static boolean watch(TextView label, String host, View... actions) {
        String text = status(label.getContext(), host);
        if (text == null) return false;
        if (actions.length == 0 && text.contentEquals(label.getText())) return true;
        label.setText(text);
        for (View action : actions) action.setEnabled(false);
        Countdown countdown = new Countdown(label, host, actions, text);
        label.addOnAttachStateChangeListener(countdown);
        if (label.isAttachedToWindow()) countdown.onViewAttachedToWindow(label);
        return true;
    }

    private static final class Countdown implements Runnable, View.OnAttachStateChangeListener {
        private final TextView label;
        private final String host;
        private final View[] actions;
        private String last;

        Countdown(TextView label, String host, View[] actions, String text) {
            this.label = label;
            this.host = host;
            this.actions = actions;
            last = text;
        }

        @Override public void onViewAttachedToWindow(View view) {
            view.postDelayed(this, REFRESH_MS);
        }

        @Override public void onViewDetachedFromWindow(View view) {
            view.removeCallbacks(this);
            view.removeOnAttachStateChangeListener(this);
        }

        @Override public void run() {
            // A new task or screen may have taken ownership of the same status label.
            if (!last.contentEquals(label.getText())) {
                label.removeOnAttachStateChangeListener(this);
                return;
            }
            String text = status(label.getContext(), host);
            if (text == null) {
                label.setText(R.string.dvrip_login_ready);
                for (View action : actions) action.setEnabled(true);
                label.removeOnAttachStateChangeListener(this);
                return;
            }
            if (!last.equals(text)) label.setText(text);
            last = text;
            label.postDelayed(this, REFRESH_MS);
        }
    }
}
