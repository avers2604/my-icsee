package myicsee.app.camera;

import myicsee.app.R;
import myicsee.core.RecordingPolicy;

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
    private AlertDialog choiceDialog;
    private Button patrolStop;
    private volatile boolean patrolCancelled;
    private boolean patrolling;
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
                choiceDialog=new AlertDialog.Builder(activity).setTitle(R.string.camera_ptz_presets).setItems(names,(d,w)->{
                    if(!closed&&!busy)run(()->current.gotoPreset(presets.get(w)));
                }).setNegativeButton(android.R.string.cancel,null).show();
            });
            if(presets.size()>=2){
                Button patrol=new Button(activity);patrol.setText(R.string.ptz_patrol);form.addView(patrol);actions.add(patrol);
                patrol.setOnClickListener(v->choosePatrol(current,presets));
                patrolStop=new Button(activity);patrolStop.setText(R.string.ptz_patrol_stop);form.addView(patrolStop);
                patrolStop.setEnabled(false);patrolStop.setOnClickListener(v->{if(patrolling){patrolCancelled=true;patrolStop.setEnabled(false);status.setText(R.string.ptz_patrol_stopping);}});
            }
            if(steps.isEmpty()){
                Button stop=new Button(activity);stop.setText(R.string.camera_ptz_stop);form.addView(stop);actions.add(stop);stop.setOnClickListener(v->run(current::stop));
            }
        }
        status.setText(actions.isEmpty()?R.string.camera_ptz_unsupported:R.string.camera_ptz_ready);
    }
    private void choosePatrol(OnvifMediaClient current,List<OnvifMediaCodec.Preset> presets){
        if(closed||busy)return;
        String[] names=new String[presets.size()];
        for(int i=0;i<names.length;i++)names[i]=presets.get(i).name;
        boolean[] chosen=new boolean[names.length];
        choiceDialog=new AlertDialog.Builder(activity).setTitle(R.string.ptz_patrol_select)
            .setMultiChoiceItems(names,chosen,(d,i,on)->chosen[i]=on)
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create();
        choiceDialog.show();
        choiceDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed||busy)return;
            int[] indices=java.util.stream.IntStream.range(0,chosen.length).filter(i->chosen[i]).toArray();
            if(!RecordingPolicy.validPatrol(indices,presets.size())){
                Toast.makeText(activity,R.string.ptz_patrol_select,Toast.LENGTH_SHORT).show();return;
            }
            choiceDialog.dismiss();
            choiceDialog=new AlertDialog.Builder(activity).setMessage(R.string.ptz_patrol_confirm)
                .setPositiveButton(android.R.string.ok,(d,w)->startPatrol(current,presets,indices))
                .setNegativeButton(android.R.string.cancel,null).show();
        });
    }
    private void startPatrol(OnvifMediaClient current,List<OnvifMediaCodec.Preset> presets,int[] indices){
        if(closed||busy||client!=current||!RecordingPolicy.validPatrol(indices,presets.size()))return;
        busy=true;patrolling=true;patrolCancelled=false;
        for(Button b:actions)b.setEnabled(false);
        patrolStop.setEnabled(true);status.setText(R.string.ptz_patrol_running);
        new Thread(()->{
            boolean ok=false,stopped=false;
            try{
                long deadline=android.os.SystemClock.elapsedRealtime()+45000L;
                for(int index:indices){
                    if(closed||patrolCancelled)break;
                    if(android.os.SystemClock.elapsedRealtime()>=deadline)throw new java.io.IOException("Patrol deadline");
                    current.gotoPreset(presets.get(index));
                    long dwell=android.os.SystemClock.elapsedRealtime()+5000L;
                    while(!closed&&!patrolCancelled&&android.os.SystemClock.elapsedRealtime()<dwell){
                        if(android.os.SystemClock.elapsedRealtime()>=deadline)throw new java.io.IOException("Patrol deadline");
                        Thread.sleep(100);
                    }
                }
                if(!closed&&patrolCancelled){current.stop();stopped=true;}
                ok=!closed&&!patrolCancelled;
            }catch(Exception ignored){}
            final int result=stopped?R.string.ptz_patrol_stopped:ok?R.string.ptz_patrol_done:R.string.camera_ptz_uncertain;
            activity.runOnUiThread(()->{
                if(closed)return;
                busy=false;patrolling=false;patrolStop.setEnabled(false);
                for(Button b:actions)b.setEnabled(true);
                status.setText(result);
            });
        },"MyICSee-ptz-patrol").start();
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
        closed=true;patrolCancelled=true;if(client!=null)client.close();client=null;
        if(choiceDialog!=null){choiceDialog.dismiss();choiceDialog=null;}
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}
    }
}
