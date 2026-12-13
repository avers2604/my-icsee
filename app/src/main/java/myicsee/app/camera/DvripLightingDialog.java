package myicsee.app.camera;

import myicsee.app.R;

import android.app.*;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;

/** No persistent additional DVRIP credentials; explicit read and confirmed single change. */
final class DvripLightingDialog implements AutoCloseable {
    private final Activity activity;private final CameraProfile camera;
    private AlertDialog dialog;private EditText user,password;
    private boolean compatibilityMode;
    private volatile DvripLightingClient client;private volatile boolean closed;
    DvripLightingDialog(Activity activity,CameraProfile camera){this.activity=activity;this.camera=camera;}
    private void replace(AlertDialog next){
        if(closed)return;
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();}
        dialog=next;next.setOnDismissListener(d->close());next.show();
        if(next.getWindow()!=null)next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private EditText field(LinearLayout form,int hint,boolean secret,String initial){
        EditText field=new EditText(activity);field.setSingleLine(true);field.setSaveEnabled(false);
        field.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
        field.setHint(hint);field.setText(initial);form.addView(field);return field;
    }
    void show(){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        user=field(form,R.string.camera_user,false,camera.user);
        password=field(form,R.string.camera_password,true,camera.password);
        CheckBox compatibility=new CheckBox(activity);compatibility.setText(R.string.dvrip_compat_mode);form.addView(compatibility);
        replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip).setMessage(
            activity.getString(R.string.camera_dvrip_consent,camera.host())).setView(form)
            .setPositiveButton(R.string.camera_dvrip_read,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            compatibilityMode=compatibility.isChecked();clearFields();
            replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip).setMessage(R.string.camera_dvrip_loading)
                .setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,compatibilityMode);client=current;
            new Thread(()->{
                DvripLightingStatus result=null; int failure=R.string.camera_dvrip_failed;
                try{if(!closed)result=current.inspect(u,p);}catch(Exception e){failure=errorText(e);}
                final DvripLightingStatus found=result;final int error=failure;
                activity.runOnUiThread(()->{
                    if(closed||activity.isFinishing())return;
                    if(found==null)message(activity.getString(error));
                    else{
                        String unknown=activity.getString(R.string.camera_dvrip_unknown);
                        String text=activity.getString(R.string.camera_dvrip_result,
                            found.white==null?unknown:found.white,found.dayNight==null?unknown:found.dayNight,
                            found.legacy==null?unknown:found.legacy);
                        if(!found.paramRead||!found.paramExRead)text+="\n"+activity.getString(R.string.camera_dvrip_partial);
                        String target=DvripWhiteLight.opposite(found.white);
                        if(target==null){message(text);return;}
                        replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip).setMessage(text)
                            .setPositiveButton("Open".equals(target)?R.string.camera_white_on:R.string.camera_white_off,
                                (d,w)->{}).setNegativeButton(android.R.string.cancel,null).create());
                        if(dialog!=null)dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(confirmView->
                            confirmWhite(u,p,found.white,target));
                    }
                });
            },"MyICSee-dvrip-lighting").start();
        });
    }
    private void confirmWhite(String u,String p,String expected,String target){
        replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip)
            .setMessage(activity.getString(R.string.camera_white_confirm,expected,target))
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip)
                .setMessage(R.string.camera_white_changing).setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,compatibilityMode);client=current;
            new Thread(()->{
                DvripLightingClient.Change result=DvripLightingClient.Change.NOT_SENT;int failure=0;
                try{if(!closed)result=current.setWhite(u,p,expected,target);}catch(Exception e){failure=errorText(e);}
                final DvripLightingClient.Change outcome=result;final int error=failure;
                activity.runOnUiThread(()->{
                    if(closed||activity.isFinishing())return;
                    if(error!=0){message(activity.getString(error));return;}
                    message(activity.getString(outcome==DvripLightingClient.Change.VERIFIED?R.string.camera_white_verified:
                        outcome==DvripLightingClient.Change.NOT_SENT?R.string.camera_white_not_sent:R.string.camera_white_uncertain));
                });
            },"MyICSee-dvrip-white").start();
        });
    }
    private static int errorText(Exception error){
        if(error instanceof DvripLightingClient.Cooldown)return R.string.dvrip_cooldown;
        if(error instanceof DvripLightingClient.LoginDenied)return ((DvripLightingClient.LoginDenied)error).code==205?R.string.dvrip_locked:R.string.dvrip_denied;
        return R.string.camera_dvrip_failed;
    }
    private void message(String text){
        replace(new AlertDialog.Builder(activity).setTitle(R.string.camera_dvrip).setMessage(text)
            .setPositiveButton(android.R.string.ok,null).create());
    }
    private void clearFields(){
        if(user!=null){user.setText("");user=null;}
        if(password!=null){password.setText("");password=null;}
    }
    @Override public void close(){
        closed=true;clearFields();if(client!=null){client.close();client=null;}
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}
    }
}
