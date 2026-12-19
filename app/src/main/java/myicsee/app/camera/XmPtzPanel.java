package myicsee.app.camera;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import myicsee.app.R;

/** One authenticated channel for a sequence of deliberate holds on the first physical lens. */
final class XmPtzPanel implements AutoCloseable, PtzTouch.Motor {
    private final Activity host;
    private final CameraProfile camera;
    private final Runnable back;
    private final List<Button> actions = new ArrayList<>();
    private final PtzTouch touch = new PtzTouch(this);
    private final Runnable refresh = this::refreshWait;
    private AlertDialog consent;
    private XmPtzSession session;
    private TextView status;
    private LinearLayout panel;
    private Button retry;
    private boolean closed, compatibility, moving, stopping;
    private int problem;
    private String previousWait;

    XmPtzPanel(Activity host, CameraProfile camera, Runnable back) {
        this.host = host;
        this.camera = camera;
        this.back = back;
    }

    void choose(LinearLayout formPanel, Runnable replaceOnvif) {
        if (closed || session != null || consent != null) return;
        if (DvripFeedback.status(host, camera.host()) != null) {
            replaceOnvif.run();
            render(formPanel);
            disconnected(null);
            return;
        }
        LinearLayout form = new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        ControlFields fields = new ControlFields(host, camera, CameraVault.controlLogin(host,camera));
        form.addView(fields);
        CheckBox compatible = new CheckBox(host);
        compatible.setText(R.string.dvrip_compat_mode);
        compatible.setChecked(compatibility);
        form.addView(compatible);
        ScrollView scroll = new ScrollView(host);
        scroll.addView(form);
        AlertDialog confirm = new AlertDialog.Builder(host).setTitle(R.string.ptz_xm)
                .setMessage(host.getString(R.string.ptz_xm_consent, camera.host()))
                .setView(scroll).setPositiveButton(R.string.ptz_xm_show, null)
                .setNegativeButton(android.R.string.cancel,null).create();
        consent = confirm;
        confirm.setOnDismissListener(d -> { fields.clear(); consent = null; });
        confirm.show();
        confirm.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (closed || session != null || !fields.ready()) return;
            compatibility = compatible.isChecked();
            DvripLightingClient client = new DvripLightingClient(host,camera,compatibility);
            client.rememberOnSuccess(fields.remember());
            SessionEvents events = new SessionEvents();
            session = new XmPtzSession(client, fields.user(), fields.password(), events);
            events.owner = session;
            confirm.dismiss();
            replaceOnvif.run();
            render(formPanel);
            session.start();
        });
    }

    private final class SessionEvents implements XmPtzSession.Listener {
        private XmPtzSession owner;
        private void post(Runnable action) {
            host.runOnUiThread(() -> {
                if (!closed && session == owner && !host.isFinishing()) action.run();
            });
        }
        @Override public void ready() {
            post(() -> {
                for (Button button : actions) button.setEnabled(true);
                status.setText(R.string.ptz_xm_ready);
            });
        }
        @Override public void stopped(boolean acknowledged) {
            post(() -> {
                touch.clear();
                stopping = moving = false;
                status.setText(acknowledged ? R.string.ptz_stopped : R.string.ptz_xm_ready);
            });
        }
        @Override public void ended(Exception failure) { post(() -> disconnected(failure)); }
    }

    private void render(LinearLayout formPanel) {
        if (status != null) status.removeCallbacks(refresh);
        panel = formPanel;
        panel.removeAllViews();
        actions.clear();
        LinearLayout heading = new LinearLayout(host);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(heading,new LinearLayout.LayoutParams(-1,-2));
        Button done = new Button(host);
        heading.addView(done,new LinearLayout.LayoutParams(0,-2,1));
        PlayerControls.tile(done,R.drawable.ic_back,R.string.nav_back);
        done.setOnClickListener(v -> back.run());
        TextView title = new TextView(host);
        title.setText(R.string.ptz_xm);
        title.setGravity(Gravity.CENTER);
        heading.addView(title,new LinearLayout.LayoutParams(0,-2,1.3f));
        status = new TextView(host);
        status.setText(R.string.ptz_connecting);
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        touch.install(panel, actions);
        for (Button button : actions) button.setEnabled(false);
        panel.addView(status,new LinearLayout.LayoutParams(-1,-2));
    }

    private void disconnected(Exception failure) {
        session = null;
        touch.clear();
        stopping = moving = false;
        for (Button button : actions) button.setEnabled(false);
        problem = failure instanceof XmPtzSession.Unconfirmed ? R.string.ptz_xm_uncertain :
                failure == null || failure instanceof DvripLightingClient.Cooldown ? R.string.ptz_reopen :
                failure instanceof DvripLightingClient.LoginDenied ? R.string.dvrip_denied : R.string.ptz_xm_offline;
        retry = new Button(host);
        panel.addView(retry, new LinearLayout.LayoutParams(-1,-2));
        PlayerControls.tile(retry, 0, R.string.ptz_xm_show);
        retry.setOnClickListener(v -> choose(panel, () -> {}));
        refreshWait();
    }

    private void refreshWait() {
        if (closed || session != null) return;
        String wait = DvripFeedback.status(host,camera.host());
        retry.setEnabled(wait == null);
        status.setAccessibilityLiveRegion(wait == null || previousWait == null
                ? View.ACCESSIBILITY_LIVE_REGION_POLITE : View.ACCESSIBILITY_LIVE_REGION_NONE);
        previousWait = wait;
        if (wait == null) {
            status.setText(problem);
        } else {
            status.setText(wait);
            status.postDelayed(refresh, 1000);
        }
    }

    @Override public boolean start(OnvifMediaCodec.Direction direction) {
        if (closed || session == null || moving || stopping || !session.press(direction)) return false;
        moving = true;
        status.setText(R.string.ptz_holding);
        return true;
    }

    @Override public void release() {
        if (session == null || !moving || stopping) return;
        stopping = true;
        session.release();
        status.setText(R.string.ptz_stopping);
    }

    @Override public void stop() {
        if (closed || session == null || stopping) return;
        stopping = true;
        session.stop();
        status.setText(R.string.ptz_stopping);
    }

    void focusLost() { touch.release(); }

    @Override public void close() {
        closed = true;
        touch.release();
        if (status != null) status.removeCallbacks(refresh);
        if (consent != null) consent.dismiss();
        if (session != null) session.close();
        session = null;
    }
}
