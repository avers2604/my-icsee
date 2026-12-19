package myicsee.app.camera;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;
import myicsee.app.R;

/** Explicitly selected vendor control for the camera's first physical channel. */
final class XmPtzPanel implements AutoCloseable {
    private final Activity host;
    private final CameraProfile camera;
    private final Runnable back;
    private final List<Button> actions = new ArrayList<>();
    private AlertDialog consent;
    private XmPtzMove inFlight;
    private TextView status;
    private Button halt;
    private boolean closed, compatibility, remember;
    private String user = "", password = "";

    XmPtzPanel(Activity host, CameraProfile camera, Runnable back) {
        this.host = host;
        this.camera = camera;
        this.back = back;
    }

    void choose(LinearLayout panel, Runnable replaceOnvif) {
        if (closed || inFlight != null || consent != null) return;
        LinearLayout form = new LinearLayout(host);
        form.setOrientation(LinearLayout.VERTICAL);
        ControlFields fields = new ControlFields(host, camera, CameraVault.controlLogin(host,camera));
        form.addView(fields);
        CheckBox compatible = new CheckBox(host);
        compatible.setText(R.string.dvrip_compat_mode);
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
            if (closed || !fields.ready()) return;
            user = fields.user();
            password = fields.password();
            remember = fields.remember();
            compatibility = compatible.isChecked();
            confirm.dismiss();
            replaceOnvif.run();
            render(panel);
        });
    }

    private void render(LinearLayout panel) {
        panel.removeAllViews();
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
        status.setText(R.string.ptz_xm_ready);
        status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE);
        halt = PtzPad.add(panel,actions,this::press);
        panel.addView(status,new LinearLayout.LayoutParams(-1,-2));
    }

    private void press(OnvifMediaCodec.Direction direction) {
        if (closed) return;
        if (inFlight != null) {
            if (direction == null) inFlight.cancel();
            return;
        }
        XmPtzMove move = new XmPtzMove(direction);
        inFlight = move;
        for (Button action : actions) action.setEnabled(action == halt && direction != null);
        status.setText(R.string.camera_ptz_sending);
        String login = user, secret = password;
        DvripLightingClient client = new DvripLightingClient(host,camera,compatibility);
        client.rememberOnSuccess(remember);
        new Thread(() -> {
            int message;
            boolean allowMove = false, allowStop = false;
            try (client) {
                client.pan(login,secret,move);
                message = move.sent() ? R.string.camera_ptz_sent : R.string.ptz_xm_cancelled;
                allowMove = true;
            } catch (DvripLightingClient.Cooldown blocked) {
                message = R.string.dvrip_cooldown;
            } catch (DvripLightingClient.LoginDenied denied) {
                message = denied.code == 205 ? R.string.dvrip_locked : R.string.dvrip_denied;
            } catch (Exception error) {
                message = move.sent() ? R.string.ptz_xm_uncertain : R.string.ptz_xm_offline;
                allowStop = move.sent();
            }
            int result = message;
            boolean ready = allowMove, stopOnly = allowStop;
            host.runOnUiThread(() -> {
                if (closed) return;
                inFlight = null;
                if (ready && move.sent()) remember = false;
                for (Button action : actions) action.setEnabled(ready || (action == halt && stopOnly));
                status.setText(result);
            });
        },"MyICSee-xm-ptz").start();
    }

    @Override public void close() {
        closed = true;
        user = password = "";
        if (consent != null) consent.dismiss();
        // The worker still owns the original connection until it sends Stop or times out.
        if (inFlight != null) inFlight.cancel();
    }
}
