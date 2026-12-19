package myicsee.app.camera;

import myicsee.app.R;
import myicsee.core.RecordingPolicy;

import android.app.*;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.util.*;

/** Live hold by default. Relative steps, presets and a single patrol load only on request. */
final class CameraPtzDialog implements AutoCloseable {
    private final Activity activity;private final CameraProfile camera;
    private volatile OnvifMediaClient client;private volatile boolean closed;
    private final ScrollView controls;
    private final LinearLayout previous;
    private final Runnable back;
    private LinearLayout panel, heading;
    private int scrollY;
    private TextView status;private boolean busy;
    private final List<Button> actions=new ArrayList<>();
    private final List<OnvifMediaCodec.Step> steps=new ArrayList<>();
    private Spinner stepPicker;
    private AlertDialog choiceDialog;
    private Button patrolStop, halt, chooseXm;
    private PtzTouch touch;
    private boolean holding;
    private final XmPtzPanel xm;
    private volatile boolean xmActive;
    private volatile boolean patrolCancelled;
    private boolean patrolling;
    CameraPtzDialog(Activity activity,CameraProfile camera,ScrollView controls,LinearLayout previous,Runnable back,boolean device){
        xm=device?new XmPtzPanel(activity,camera,back):null;
        this.activity=activity;this.camera=camera;this.controls=controls;this.previous=previous;this.back=back;
    }
    void show(){
        LinearLayout form=new LinearLayout(activity);
        panel=form;
        form.setOrientation(LinearLayout.VERTICAL);
        scrollY=controls.getScrollY();
        controls.removeView(previous);
        controls.addView(form,new ScrollView.LayoutParams(-1,-2));
        controls.scrollTo(0,0);
        prepare(false);
    }
    private void resetPanel(){
        panel.removeAllViews();
        actions.clear();
        steps.clear();
        halt=null;
        stepPicker=null;
        touch=null;
        heading=new LinearLayout(activity);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(heading,new LinearLayout.LayoutParams(-1,-2));
        Button done=new Button(activity);
        heading.addView(done,new LinearLayout.LayoutParams(0,-2,1));
        PlayerControls.tile(done,R.drawable.ic_back,R.string.nav_back);
        done.setOnClickListener(v->back.run());
        status=new TextView(activity);
        status.setTextColor(0xffb3c5d8);
        status.setGravity(Gravity.CENTER);
        status.setTextSize(14);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setText(camera.hasOnvif()?R.string.camera_ptz_loading:R.string.ptz_rtsp);
        panel.addView(status,new LinearLayout.LayoutParams(-1,-2));
        if(xm!=null){
            chooseXm=option(R.string.ptz_xm,()->xm.choose(panel,()->{
                xmActive=true;
                if(client!=null)client.close();
                controls.scrollTo(0,0);
            }));
        }
        controls.scrollTo(0,0);
    }
    private Button option(int label,Runnable next){
        Button b=new Button(activity);
        panel.addView(b,new LinearLayout.LayoutParams(-1,-2));
        PlayerControls.tile(b,0,label);
        b.setOnClickListener(v->{if(!closed&&!busy&&!xmActive)next.run();});
        return b;
    }
    private void prepare(boolean detailed){
        if(closed||busy||xmActive)return;
        if(client!=null){client.close();client=null;}
        resetPanel();
        if(!camera.hasOnvif())return;
        new Thread(()->{
            try{
                OnvifMediaClient current=new OnvifMediaClient(activity,new OnvifDiscovery.Result(camera.host(),camera.deviceService),camera.user,camera.password);
                client=current;if(closed||xmActive){current.close();return;}
                if(detailed)current.preparePtz(camera.profileToken);
                else current.prepareLivePtz(camera.profileToken);
                activity.runOnUiThread(()->{
                    if(!closed&&!xmActive&&client==current)render(panel,current,detailed);
                });
            }catch(Exception failure){
                activity.runOnUiThread(()->{
                    if(closed||xmActive)return;
                    status.setText(error(failure,R.string.camera_ptz_failed));
                    OnvifMediaClient current=client;
                    if(current!=null&&current.canTryManualPtz()){
                        status.setText(R.string.ptz_service_timeout);
                        option(R.string.ptz_direct,()->{
                            try{
                                current.prepareManualPtz(camera.profileToken);
                                resetPanel();
                                render(panel,current,false);
                            }catch(Exception invalid){status.setText(R.string.ptz_service_error);}
                        });
                    }
                    option(R.string.ptz_reload,()->prepare(false));
                    if(!detailed&&!(failure instanceof CameraAccessDenied))option(R.string.ptz_details,()->prepare(true));
                });
            }
        },"MyICSee-ptz-prepare").start();
    }
    private static int error(Exception cause,int fallback){
        if(cause instanceof CameraAccessDenied)return R.string.ptz_denied;
        if(cause instanceof DiscoveryFailure failure)return failure.messageRes;
        if(cause instanceof OnvifFailure failure)return failure.messageRes;
        if(cause instanceof OnvifFailure.Unsupported)return R.string.ptz_command_unsupported;
        return fallback;
    }
    private void render(LinearLayout form,OnvifMediaClient current,boolean detailed){
        if(chooseXm!=null)form.removeView(chooseXm);
        for(OnvifMediaCodec.Step step:OnvifMediaCodec.Step.values())if(current.supports(step))steps.add(step);
        // Prefer a hold when supported. Keep single steps for relative-only cameras.
        if(steps.remove(OnvifMediaCodec.Step.PULSE))steps.add(0,OnvifMediaCodec.Step.PULSE);
        if(!steps.isEmpty()){
            stepPicker=new Spinner(activity);String[] labels=new String[steps.size()];
            for(int i=0;i<labels.length;i++)labels[i]=activity.getString(switch(steps.get(i)){
                case SMALL -> R.string.camera_ptz_small;
                case MEDIUM -> R.string.camera_ptz_medium;
                case LARGE -> R.string.camera_ptz_large;
                case PULSE -> R.string.ptz_pulse;
            });
            ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,labels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            stepPicker.setAdapter(adapter);
            stepPicker.setMinimumHeight(Math.round(48*activity.getResources().getDisplayMetrics().density));
            heading.addView(stepPicker,new LinearLayout.LayoutParams(0,-2,1.3f));
            form.removeView(status);
            touch=new PtzTouch(new PtzTouch.Motor(){
                @Override public boolean continuous(){return selected()==OnvifMediaCodec.Step.PULSE;}
                @Override public void step(OnvifMediaCodec.Direction dir){
                    if(closed||client!=current||busy)return;
                    OnvifMediaCodec.Step step=selected();
                    run(()->current.move(dir,step));
                }
                @Override public boolean start(OnvifMediaCodec.Direction dir){
                    if(closed||client!=current||busy)return false;
                    current.armHold();
                    holding=true;
                    run(()->current.hold(dir));
                    return true;
                }
                @Override public void release(){
                    current.endHold();
                    if(holding&&!closed)status.setText(R.string.ptz_stopping);
                }
                @Override public void stop(){
                    if(closed||client!=current)return;
                    if(holding)release();
                    else if(!busy)run(current::stop);
                }
            });
            halt=touch.install(form,actions);
            form.addView(status,new LinearLayout.LayoutParams(-1,-2));
        }
        List<OnvifMediaCodec.Preset> presets=current.presets();
        if(!presets.isEmpty()){
            Button preset=new Button(activity);preset.setText(R.string.camera_ptz_presets);form.addView(preset,new LinearLayout.LayoutParams(-1,-2));PlayerControls.tile(preset,0,0);actions.add(preset);
            preset.setOnClickListener(v->{
                String[] names=new String[presets.size()];for(int i=0;i<names.length;i++)names[i]=presets.get(i).name;
                choiceDialog=new AlertDialog.Builder(activity).setTitle(R.string.camera_ptz_presets).setItems(names,(d,w)->{
                    if(!closed&&!busy)run(()->current.gotoPreset(presets.get(w)));
                }).setNegativeButton(android.R.string.cancel,null).show();
            });
            if(presets.size()>=2){
                Button patrol=new Button(activity);patrol.setText(R.string.ptz_patrol);form.addView(patrol,new LinearLayout.LayoutParams(-1,-2));PlayerControls.tile(patrol,0,0);actions.add(patrol);
                patrol.setOnClickListener(v->choosePatrol(current,presets));
                patrolStop=new Button(activity);patrolStop.setText(R.string.ptz_patrol_stop);form.addView(patrolStop,new LinearLayout.LayoutParams(-1,-2));PlayerControls.tile(patrolStop,0,0);
                patrolStop.setVisibility(View.GONE);patrolStop.setOnClickListener(v->{if(patrolling){patrolCancelled=true;patrolStop.setEnabled(false);status.setText(R.string.ptz_patrol_stopping);}});
            }
            if(steps.isEmpty()){
                Button stop=new Button(activity);stop.setText(R.string.camera_ptz_stop);form.addView(stop,new LinearLayout.LayoutParams(-1,-2));PlayerControls.tile(stop,0,0);actions.add(stop);stop.setOnClickListener(v->run(current::stop));
            }
        }
        status.setText(actions.isEmpty()?R.string.camera_ptz_unsupported:
                current.manualPtz()?R.string.ptz_try_hold:steps.contains(OnvifMediaCodec.Step.PULSE)?
                R.string.ptz_live_ready:R.string.camera_ptz_ready);
        if(chooseXm!=null){
            form.addView(chooseXm,new LinearLayout.LayoutParams(-1,-2));
            actions.add(chooseXm);
        }
        actions.add(option(detailed?R.string.ptz_reload:R.string.ptz_details,()->prepare(!detailed)));
    }
    private OnvifMediaCodec.Step selected(){
        int index=stepPicker.getSelectedItemPosition();
        return steps.get(index<0||index>=steps.size()?0:index);
    }
    void focusLost(){
        if(touch!=null)touch.release();
        if(xm!=null)xm.focusLost();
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
        if(stepPicker!=null)stepPicker.setEnabled(false);
        for(Button b:actions)b.setEnabled(false);
        patrolStop.setVisibility(View.VISIBLE);patrolStop.setEnabled(true);status.setText(R.string.ptz_patrol_running);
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
                busy=false;patrolling=false;patrolStop.setVisibility(View.GONE);
                if(stepPicker!=null)stepPicker.setEnabled(true);
                for(Button b:actions)b.setEnabled(true);
                status.setText(result);
            });
        },"MyICSee-ptz-patrol").start();
    }
    private interface Command {void execute()throws Exception;}
    private void run(Command command){
        if(closed||busy)return;
        busy=true;
        if(stepPicker!=null)stepPicker.setEnabled(false);
        // Keep the initiating View enabled so it can still deliver UP or CANCEL.
        for(Button b:actions)b.setEnabled(holding&&(b==halt||b.getTag() instanceof OnvifMediaCodec.Direction));
        boolean live=holding;
        status.setText(live?R.string.ptz_holding:R.string.camera_ptz_sending);
        new Thread(()->{
            if(closed)return;
            int message;
            try{command.execute();message=live?R.string.ptz_hold_finished:R.string.camera_ptz_sent;}
            catch(Exception failure){message=error(failure,R.string.camera_ptz_uncertain);}
            final int result=message;
            activity.runOnUiThread(()->{if(closed)return;
                if(touch!=null)touch.clear();
                if(stepPicker!=null)stepPicker.setEnabled(true);
                holding=busy=false;
                for(Button b:actions)b.setEnabled(true);
                status.setText(result);});
        },"MyICSee-ptz-command").start();
    }
    @Override public void close(){
        closed=true;focusLost();patrolCancelled=true;if(xm!=null)xm.close();if(client!=null)client.close();client=null;
        if(choiceDialog!=null){choiceDialog.dismiss();choiceDialog=null;}
        if(panel!=null&&panel.getParent()==controls){
            controls.removeView(panel);panel=null;
            controls.addView(previous,new ScrollView.LayoutParams(-1,-2));
            controls.post(()->{if(previous.getParent()==controls)controls.scrollTo(0,scrollY);});
        }
    }
}
