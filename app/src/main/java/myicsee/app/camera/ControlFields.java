package myicsee.app.camera;

import android.content.Context;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import myicsee.app.R;

/** The user starts one guest or named request. Never substitute a guessed account. */
final class ControlFields extends LinearLayout {
    private final EditText login, secret;
    private final CheckBox remember;
    private final Button toggle;
    private final LinearLayout details;
    private final CameraProfile camera;

    ControlFields(Context context, CameraProfile camera, CameraProfile initial) {
        this(context,camera,initial.user,initial.password);
    }

    ControlFields(Context context, CameraProfile camera, String user, String password) {
        super(context);
        this.camera = camera;
        setOrientation(VERTICAL);
        setSaveEnabled(false);
        toggle = new Button(context);
        toggle.setAllCaps(false);
        addView(toggle,new LayoutParams(-1,-2));
        details = new LinearLayout(context);
        details.setOrientation(VERTICAL);
        addView(details,new LayoutParams(-1,-2));
        login = field(R.string.camera_user,false,user);
        secret = field(R.string.camera_password,true,password);
        remember = new CheckBox(context);
        remember.setText(R.string.control_remember);
        remember.setSaveEnabled(false);
        details.addView(remember);
        Button restore = new Button(context);
        restore.setAllCaps(false);
        restore.setText(R.string.control_reset);
        details.addView(restore,new LayoutParams(-1,-2));
        restore.setOnClickListener(v -> {
            if (!CameraVault.forgetControls(context,camera.id)) {
                Toast.makeText(context,R.string.save_error,Toast.LENGTH_SHORT).show();
                return;
            }
            login.setText(camera.user);
            secret.setText(camera.password);
            remember.setChecked(false);
            expanded(false);
        });
        expanded(false);
        toggle.setOnClickListener(v -> expanded(details.getVisibility()!=View.VISIBLE));
    }

    private EditText field(int hint, boolean password, String value) {
        EditText f = new EditText(getContext());
        f.setSingleLine(true);
        f.setSaveEnabled(false);
        f.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        f.setInputType(InputType.TYPE_CLASS_TEXT | (password?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        if (password) f.setTransformationMethod(new android.text.method.PasswordTransformationMethod() {
            @Override public CharSequence getTransformation(CharSequence source, View view) {
                // No last-character echo on screen captures. Length follows the mutable Editable.
                return new CharSequence() {
                    public int length() { return source.length(); }
                    public char charAt(int index) { return '•'; }
                    public CharSequence subSequence(int start, int end) {
                        char[] dots = new char[end - start];
                        java.util.Arrays.fill(dots, '•');
                        return new String(dots);
                    }
                    @Override public String toString() { return subSequence(0, length()).toString(); }
                };
            }
        });
        f.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(128)});
        f.setHint(hint);
        f.setText(value);
        details.addView(f,new LayoutParams(-1,-2));
        return f;
    }

    private void expanded(boolean open) {
        details.setVisibility(open?View.VISIBLE:View.GONE);
        toggle.setText(open?R.string.control_fold:user().isEmpty()?R.string.control_guest:R.string.control_saved);
    }

    static boolean valid(String user, String password) {
        return OnvifMediaCodec.credential(user) && OnvifMediaCodec.credential(password)
                && (user.isEmpty()?password.isEmpty():!user.trim().isEmpty());
    }

    boolean ready() {
        if (valid(user(),password())) return true;
        expanded(true);
        login.setError(getContext().getString(R.string.control_invalid));
        return false;
    }

    String user() { return login.getText().toString(); }
    String password() { return secret.getText().toString(); }
    boolean remember() { return remember.isChecked(); }
    void clear() { login.setText(""); secret.setText(""); remember.setChecked(false); }
}
