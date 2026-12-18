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
    private boolean compatibilityMode;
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
        CheckBox compatibility=new CheckBox(activity);compatibility.setText(R.string.dvrip_compat_mode);form.addView(compatibility);
        replace(builder().setMessage(activity.getString(R.string.camera_dvrip_consent,camera.host())).setView(form)
            .setPositiveButton(R.string.smart_read,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            compatibilityMode=compatibility.isChecked();clearFields();working();
            DvripLightingClient current=new DvripLightingClient(activity,camera,compatibilityMode);client=current;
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
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        TextView summary=new TextView(activity);summary.setText(text);form.addView(summary);
        for(DvripSmartField field:DvripSmartField.values()){
            if(field==DvripSmartField.TRACKING)continue; // Managed by the verified person tracking screen.
            Integer value=s.value(field);if(value==null)continue;
            if(field==DvripSmartField.HUMAN && value==1 && !Integer.valueOf(0).equals(s.tracking))continue;
            Button edit=new Button(activity);edit.setAllCaps(false);
            edit.setText(activity.getString(R.string.smart_property,activity.getString(label(field)),display(field,value)));
            form.addView(edit);edit.setOnClickListener(v->editValue(u,p,field,value));
        }
        if(s.abilities.siren){
            for(boolean on:new boolean[]{true,false}){
                Button siren=new Button(activity);siren.setAllCaps(false);siren.setText(on?R.string.siren_on:R.string.siren_off);
                form.addView(siren);siren.setOnClickListener(v->confirmSiren(u,p,on));
            }
        }
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        replace(builder().setView(scroll).setNegativeButton(android.R.string.cancel,null).create());
    }
    private int label(DvripSmartField field){
        switch(field){
            case TRACKING:return R.string.smart_field_tracking;
            case RETURN_TIME:return R.string.smart_field_return;
            case HUMAN:return R.string.smart_field_human;
            case BOX:return R.string.smart_field_box;
            case MOTION:return R.string.smart_field_motion;
            case SENSITIVITY:return R.string.smart_field_sensitivity;
            case BEEP:return R.string.smart_field_beep;
            case ALARM_LIGHT:return R.string.smart_field_alarm_light;
            case NIGHT_VISION:return R.string.smart_field_night_vision;
            case NIGHT_ENHANCE:return R.string.smart_field_night_enhance;
            case DAY_NIGHT:return R.string.smart_field_day_night;
            default:throw new IllegalArgumentException("Unknown field");
        }
    }
    private String display(DvripSmartField field,int value){
        if(field==DvripSmartField.DAY_NIGHT)return activity.getString(new int[]{R.string.night_auto,R.string.night_day,R.string.night_night,R.string.night_schedule}[value]);
        return field.toggle()?flag(value==1):number(value);
    }
    private void editValue(String u,String p,DvripSmartField field,int expected){
        if(field==DvripSmartField.DAY_NIGHT){
            String[] options=new String[4];for(int i=0;i<4;i++)options[i]=display(field,i);
            replace(builder().setSingleChoiceItems(options,expected,(di,target)->{if(target!=expected)confirm(u,p,field,expected,target);}).setNegativeButton(android.R.string.cancel,null).create());return;
        }
        if(field.toggle()){confirm(u,p,field,expected,1-expected);return;}
        EditText value=new EditText(activity);value.setInputType(InputType.TYPE_CLASS_NUMBER);
        value.setSingleLine(true);value.setSaveEnabled(false);
        value.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(4)});
        value.setText(activity.getString(R.string.device_number,expected));
        replace(builder().setMessage(activity.getString(R.string.smart_range,field.min,field.max)).setView(value)
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            try{
                int target=Integer.parseInt(value.getText().toString());
                if(!field.valid(target)||target==expected)throw new NumberFormatException();
                confirm(u,p,field,expected,target);
            }catch(NumberFormatException e){value.setError(activity.getString(R.string.smart_invalid_value));}
        });
    }
    private void confirm(String u,String p,DvripSmartField field,int expected,int target){
        replace(builder().setMessage(activity.getString(R.string.smart_change_confirm,activity.getString(label(field)),display(field,expected),display(field,target))).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;working();
            DvripLightingClient current=new DvripLightingClient(activity,camera,compatibilityMode);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripLightingClient.Change result=current.setSmart(u,p,field,expected,target);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(result==DvripLightingClient.Change.VERIFIED?R.string.smart_verified:
                        result==DvripLightingClient.Change.NOT_SENT?R.string.smart_not_sent:R.string.smart_uncertain);});
                }catch(Exception e){failure(e);}
            },"MyICSee-smart-write").start();
        });
    }
    private void confirmSiren(String u,String p,boolean on){
        replace(builder().setMessage(on?R.string.siren_confirm_on:R.string.siren_confirm_off).setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;working();
            DvripLightingClient current=new DvripLightingClient(activity,camera,compatibilityMode);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripLightingClient.SirenResult result=current.setSiren(u,p,on);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(result==DvripLightingClient.SirenResult.ACKNOWLEDGED?R.string.siren_ack:
                        result==DvripLightingClient.SirenResult.NOT_SENT?R.string.smart_not_sent:R.string.smart_uncertain);});
                }catch(Exception e){failure(e);}
            },"MyICSee-siren").start();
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
