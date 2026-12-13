package myicsee.app.camera;

import android.app.*;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import myicsee.app.R;

/** Explicit foreground DVRIP smart inspection, one optional typed tracking change. */
final class DvripSmartDialog implements AutoCloseable {
    private final Activity activity;private final CameraProfile camera;
    private AlertDialog dialog;private EditText user,password;
    private volatile DvripLightingClient client;private volatile boolean closed;
    DvripSmartDialog(Activity activity,CameraProfile camera){this.activity=activity;this.camera=camera;}
    private void replace(AlertDialog next){
        if(closed)return;
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();}
        dialog=next;next.setOnDismissListener(d->close());next.show();
        if(next.getWindow()!=null)next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private AlertDialog.Builder builder(){return new AlertDialog.Builder(activity).setTitle(R.string.smart_title);}
    private EditText field(LinearLayout form,int hint,boolean secret,String initial){
        EditText f=new EditText(activity);f.setSingleLine(true);f.setSaveEnabled(false);
        f.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        f.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        f.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
        f.setHint(hint);f.setText(initial);form.addView(f);return f;
    }
    void show(){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        user=field(form,R.string.camera_user,false,camera.user);
        password=field(form,R.string.camera_password,true,camera.password);
        replace(builder().setMessage(activity.getString(R.string.camera_dvrip_consent,camera.host())).setView(form)
            .setPositiveButton(R.string.smart_read,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            clearFields();working();
            DvripLightingClient current=new DvripLightingClient(activity,camera);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripSmartStatus s=current.inspectSmart(u,p);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())showResult(s,u,p);});
                }catch(Exception e){failure(e);}
            },"MyICSee-smart-read").start();
        });
    }
    private String flag(Boolean value){return activity.getString(value==null?R.string.camera_dvrip_unknown:value?R.string.smart_on:R.string.smart_off);}
    private String number(Integer value){return value==null?activity.getString(R.string.camera_dvrip_unknown):value.toString();}
    private void showResult(DvripSmartStatus s,String u,String p){
        String text=activity.getString(R.string.smart_result,flag(s.tracking==null?null:s.tracking==1),number(s.returnTime),
            flag(s.human),flag(s.box),flag(s.motion),number(s.sensitivity),flag(s.beep),flag(s.alarmLight));
        AlertDialog.Builder b=builder().setMessage(text).setNegativeButton(android.R.string.cancel,null);
        if(s.tracking==null){replace(b.create());return;}
        int expected=s.tracking,target=1-expected;
        replace(b.setPositiveButton(target==1?R.string.smart_track_on:R.string.smart_track_off,null).create());
        if(dialog!=null)dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->confirm(u,p,expected,target));
    }
    private void confirm(String u,String p,int expected,int target){
        replace(builder().setMessage(R.string.smart_confirm).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;working();
            DvripLightingClient current=new DvripLightingClient(activity,camera);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripLightingClient.Change result=current.setTracking(u,p,expected,target);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(result==DvripLightingClient.Change.VERIFIED?R.string.smart_verified:
                        result==DvripLightingClient.Change.NOT_SENT?R.string.smart_not_sent:R.string.smart_uncertain);});
                }catch(Exception e){failure(e);}
            },"MyICSee-smart-write").start();
        });
    }
    private void working(){replace(builder().setMessage(R.string.camera_dvrip_loading).setNegativeButton(android.R.string.cancel,null).create());}
    private void failure(Exception e){
        int error=e instanceof DvripLightingClient.Cooldown?R.string.dvrip_cooldown:
            e instanceof DvripLightingClient.LoginDenied?(((DvripLightingClient.LoginDenied)e).code==205?R.string.dvrip_locked:R.string.dvrip_denied):R.string.camera_dvrip_failed;
        activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(error);});
    }
    private void message(int text){replace(builder().setMessage(text).setPositiveButton(android.R.string.ok,null).create());}
    private void clearFields(){
        if(user!=null){user.setText("");user=null;}
        if(password!=null){password.setText("");password=null;}
    }
    @Override public void close(){
        closed=true;clearFields();if(client!=null){client.close();client=null;}
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}
    }
}
