package myicsee.app.camera;

import myicsee.app.R;

import android.app.*;
import android.view.View;
import android.widget.*;
import java.util.*;

/** Finite one-click PTZ moves only, no automatic repeats or continuous movement. */
final class CameraPtzDialog implements AutoCloseable {
    private final Activity activity;private final CameraProfile camera;
    private volatile OnvifMediaClient client;private volatile boolean closed;
    private AlertDialog dialog;private TextView status;private boolean busy;
    private final List<Button> actions=new ArrayList<>();
    private final List<OnvifMediaCodec.Step> steps=new ArrayList<>();
    private Spinner stepPicker;
    CameraPtzDialog(Activity activity,CameraProfile camera){this.activity=activity;this.camera=camera;}
    void show(){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(activity);status.setText(R.string.camera_ptz_loading);form.addView(status);
        dialog=new AlertDialog.Builder(activity).setTitle(R.string.camera_ptz).setView(form)
            .setNegativeButton(android.R.string.cancel,null).create();
        dialog.setOnDismissListener(d->close());dialog.show();
        new Thread(()->{
            try{
                OnvifMediaClient current=new OnvifMediaClient(activity,new OnvifDiscovery.Result(camera.host(),camera.deviceService),camera.user,camera.password);
                client=current;if(closed){current.close();return;}
                current.preparePtz(camera.profileToken);
                activity.runOnUiThread(()->{if(!closed)render(form,current);});
            }catch(Exception failure){activity.runOnUiThread(()->{if(!closed)status.setText(R.string.camera_ptz_failed);});}
        },"MyICSee-ptz-prepare").start();
    }
    private void render(LinearLayout form,OnvifMediaClient current){
        for(OnvifMediaCodec.Step step:OnvifMediaCodec.Step.values())if(current.supports(step))steps.add(step);
        if(!steps.isEmpty()){
            stepPicker=new Spinner(activity);String[] labels=new String[steps.size()];
            for(int i=0;i<labels.length;i++)labels[i]=activity.getString(steps.get(i)==OnvifMediaCodec.Step.SMALL?R.string.camera_ptz_small:steps.get(i)==OnvifMediaCodec.Step.MEDIUM?R.string.camera_ptz_medium:R.string.camera_ptz_large);
            ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);stepPicker.setAdapter(adapter);form.addView(stepPicker);
            row(form,new String[]{"","↑",""},new OnvifMediaCodec.Direction[]{null,OnvifMediaCodec.Direction.UP,null});
            row(form,new String[]{"←","STOP","→"},new OnvifMediaCodec.Direction[]{OnvifMediaCodec.Direction.LEFT,null,OnvifMediaCodec.Direction.RIGHT});
            row(form,new String[]{"","↓",""},new OnvifMediaCodec.Direction[]{null,OnvifMediaCodec.Direction.DOWN,null});
        }
        List<OnvifMediaCodec.Preset> presets=current.presets();
        if(!presets.isEmpty()){
            Button preset=new Button(activity);preset.setText(R.string.camera_ptz_presets);form.addView(preset);actions.add(preset);
            preset.setOnClickListener(v->{
                String[] names=new String[presets.size()];for(int i=0;i<names.length;i++)names[i]=presets.get(i).name;
                new AlertDialog.Builder(activity).setTitle(R.string.camera_ptz_presets).setItems(names,(d,w)->{
                    if(!closed&&!busy)run(()->current.gotoPreset(presets.get(w)));
                }).setNegativeButton(android.R.string.cancel,null).show();
            });
            if(steps.isEmpty()){
                Button stop=new Button(activity);stop.setText(R.string.camera_ptz_stop);form.addView(stop);actions.add(stop);stop.setOnClickListener(v->run(current::stop));
            }
        }
        status.setText(actions.isEmpty()?R.string.camera_ptz_unsupported:R.string.camera_ptz_ready);
    }
    private void row(LinearLayout form,String[] labels,OnvifMediaCodec.Direction[] directions){
        LinearLayout row=new LinearLayout(activity);row.setOrientation(LinearLayout.HORIZONTAL);form.addView(row);
        for(int i=0;i<labels.length;i++){
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-2,1);
            if(labels[i].isEmpty()){row.addView(new View(activity),params);continue;}
            Button button=new Button(activity);button.setText(labels[i]);row.addView(button,params);actions.add(button);
            OnvifMediaCodec.Direction direction=directions[i];
            button.setOnClickListener(v->{
                OnvifMediaClient current=client;if(current==null||closed||busy)return;
                if(direction==null)run(current::stop);
                else{OnvifMediaCodec.Step step=steps.get(stepPicker.getSelectedItemPosition());run(()->current.move(direction,step));}
            });
        }
    }
    private interface Command {void execute()throws Exception;}
    private void run(Command command){
        if(closed||busy)return;busy=true;for(Button b:actions)b.setEnabled(false);status.setText(R.string.camera_ptz_sending);
        new Thread(()->{
            boolean ok=false;try{if(!closed){command.execute();ok=true;}}catch(Exception ignored){}
            final boolean sent=ok;
            activity.runOnUiThread(()->{if(closed)return;busy=false;for(Button b:actions)b.setEnabled(true);
                status.setText(sent?R.string.camera_ptz_sent:R.string.camera_ptz_uncertain);});
        },"MyICSee-ptz-command").start();
    }
    @Override public void close(){
        closed=true;if(client!=null)client.close();client=null;
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}
    }
}
