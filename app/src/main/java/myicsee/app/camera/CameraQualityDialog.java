package myicsee.app.camera;

import android.app.*;
import android.view.WindowManager;
import java.io.IOException;
import java.util.*;
import myicsee.app.R;
import myicsee.core.QualityProfiles;

/** Read-only ONVIF quality profile selection. No camera encoder configuration writes. */
final class CameraQualityDialog implements AutoCloseable {
    interface Selection { void selected(CameraProfile playback); }
    private final Activity activity;
    private final CameraProfile anchor,current;
    private final String expectedSource;
    private final Selection selection;
    private volatile OnvifMediaClient client;
    private volatile boolean closed;
    private AlertDialog dialog;
    CameraQualityDialog(Activity activity,CameraProfile anchor,CameraProfile current,String expectedSource,Selection selection){
        this.activity=activity;this.anchor=anchor;this.current=current;this.expectedSource=expectedSource;this.selection=selection;
    }
    private void replace(AlertDialog next){
        if(closed)return;
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();}
        dialog=next;next.setOnDismissListener(d->close());next.show();
        if(next.getWindow()!=null)next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private AlertDialog.Builder builder(){return new AlertDialog.Builder(activity).setTitle(R.string.quality_title);}
    private void message(int id){replace(builder().setMessage(id).setPositiveButton(android.R.string.ok,null).create());}
    void show(){
        replace(builder().setMessage(R.string.quality_loading).setNegativeButton(android.R.string.cancel,null).create());
        new Thread(()->{
            try{
                if(closed)return;
                OnvifMediaClient connection=new OnvifMediaClient(activity,new OnvifDiscovery.Result(anchor.host(),anchor.deviceService),anchor.user,anchor.password);
                client=connection;if(closed){connection.close();return;}
                List<OnvifMediaCodec.Profile> profiles=connection.profiles();
                OnvifMediaCodec.Profile original=null;
                for(OnvifMediaCodec.Profile p:profiles)if(anchor.profileToken.equals(p.token)){if(original!=null)throw new IOException("Duplicate profile");original=p;}
                if(original==null||original.sourceToken.isEmpty()||(!expectedSource.isEmpty()&&!expectedSource.equals(original.sourceToken)))
                    throw new IOException("Unknown or changed video source");
                List<OnvifMediaCodec.Profile> choices=new ArrayList<>();
                for(OnvifMediaCodec.Profile p:profiles)
                    if(QualityProfiles.eligible(original.sourceToken,p.sourceToken,p.token,p.encoding,new myicsee.core.FrameSize(p.width,p.height)))choices.add(p);
                choices.sort(Comparator.comparingLong(OnvifMediaCodec.Profile::pixels).thenComparing(p->p.encoding).thenComparing(p->p.name));
                activity.runOnUiThread(()->{
                    if(closed||activity.isFinishing())return;
                    if(choices.isEmpty()){message(R.string.quality_unknown);return;}
                    String[] labels=new String[choices.size()];int active=-1;
                    for(int i=0;i<choices.size();i++){
                        OnvifMediaCodec.Profile p=choices.get(i);
                        labels[i]=p.name+" · "+p.width+" × "+p.height+" · "+p.encoding;
                        if(current.profileToken.equals(p.token))active=i;
                    }
                    replace(builder().setSingleChoiceItems(labels,active,(d,index)->{
                        if(!closed)resolve(connection,choices.get(index));
                    }).setNegativeButton(android.R.string.cancel,null).create());
                });
            }catch(Exception e){activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(R.string.quality_unknown);});}
        },"MyICSee-quality-profiles").start();
    }
    private void resolve(OnvifMediaClient connection,OnvifMediaCodec.Profile choice){
        if(current.profileToken.equals(choice.token)){close();return;}
        replace(builder().setMessage(R.string.quality_loading).setNegativeButton(android.R.string.cancel,null).create());
        new Thread(()->{
            try{
                if(closed)return;
                String uri=connection.stream(choice);
                CameraProfile playback=CameraProfile.of(anchor.id,anchor.name,uri,anchor.user,anchor.password);
                if(playback==null||!anchor.host().equals(playback.host())||current.endpoint.equals(uri))
                    throw new IOException("Unchanged or invalid endpoint");
                final CameraProfile resolved=playback.withOnvif(anchor.deviceService,choice.token);
                if(resolved==null)throw new IOException("Invalid profile");
                activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing()){close();selection.selected(resolved);}});
            }catch(Exception e){activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(R.string.quality_failed);});}
            finally{connection.close();}
        },"MyICSee-quality-uri").start();
    }
    @Override public void close(){
        closed=true;OnvifMediaClient c=client;client=null;if(c!=null)c.close();
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}
    }
}
