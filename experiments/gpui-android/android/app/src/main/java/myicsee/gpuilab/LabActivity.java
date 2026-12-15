package myicsee.gpuilab;

import android.app.NativeActivity;
import android.os.Bundle;
import android.view.WindowManager;

/** Minimal host candidate; no external intent handling or permission requests. */
public final class LabActivity extends NativeActivity {
    @Override
    protected void onCreate(Bundle state) {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        System.loadLibrary("myicsee_gpui_lab");
        super.onCreate(state);
    }
}
