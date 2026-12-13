package myicsee.app.camera;

import android.app.*;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import myicsee.app.R;
import myicsee.core.ArchiveBrowse;
import android.graphics.Bitmap;

/** Read-only SD catalogue, one camera-local day, explicit credentials and cancel. */
final class DvripArchiveDialog implements AutoCloseable {
    private final Activity activity;private final CameraProfile camera;
    private AlertDialog dialog;private DatePickerDialog datePicker;private EditText user,password;private LocalDate date=LocalDate.now();
    private volatile DvripLightingClient client;private volatile boolean closed;
    private ArchivePlaybackDialog playback;
    private ArchiveSegmentDialog segment;
    private ArchiveExportDialog exporter;
    private AlertDialog overlap;
    private final java.util.LinkedHashMap<ImageView,Bitmap> thumbnails=new java.util.LinkedHashMap<>();
    private Integer eventChannel;private boolean fromEvent;
    DvripArchiveDialog(Activity activity,CameraProfile camera){this.activity=activity;this.camera=camera;}
    DvripArchiveDialog(Activity activity,CameraProfile camera,LocalDate initialDay,Integer channel){
        this(activity,camera);this.date=initialDay;this.eventChannel=channel;this.fromEvent=true;
    }
    private AlertDialog.Builder builder(){return new AlertDialog.Builder(activity).setTitle(R.string.archive_title);}
    private void replace(AlertDialog next){
        if(closed)return;
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();}
        dialog=next;next.setOnDismissListener(d->close());next.show();
        if(next.getWindow()!=null)next.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    private EditText field(LinearLayout form,int hint,boolean secret,String initial){
        EditText f=new EditText(activity);f.setSingleLine(true);f.setSaveEnabled(false);
        f.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        f.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        f.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(128)});
        f.setHint(hint);f.setText(initial);form.addView(f);return f;
    }
    void show(){showForm(camera.user,camera.password,false,null,false);}
    private void showForm(String initialUser,String initialPassword,boolean compat,Integer count,boolean checked){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        if(fromEvent){TextView hint=new TextView(activity);hint.setText(activity.getString(R.string.events_archive_note)+
            (eventChannel==null?"": "\n"+activity.getString(R.string.channel_number,eventChannel)));form.addView(hint);}
        user=field(form,R.string.camera_user,false,initialUser);password=field(form,R.string.camera_password,true,initialPassword);
        Button pick=new Button(activity);pick.setAllCaps(false);pick.setText(date.toString());form.addView(pick);
        pick.setOnClickListener(v->{
            datePicker=new DatePickerDialog(activity,(view,y,m,d)->{
                if(!closed){date=LocalDate.of(y,m+1,d);pick.setText(date.toString());}
            },date.getYear(),date.getMonthValue()-1,date.getDayOfMonth());
            datePicker.show();
        });
        CheckBox compatibility=new CheckBox(activity);compatibility.setText(R.string.dvrip_compat_mode);compatibility.setChecked(compat);form.addView(compatibility);
        TextView channelInfo=new TextView(activity);channelInfo.setText(count!=null?activity.getString(R.string.channels_reported,count):activity.getString(checked?R.string.channels_unknown:R.string.channels_hint));form.addView(channelInfo);
        Spinner channels=new Spinner(activity);String[] choices=new String[count==null?1:count];
        for(int i=0;i<choices.length;i++)choices[i]=activity.getString(R.string.channel_number,i);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,choices);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);channels.setAdapter(adapter);form.addView(channels);
        if(eventChannel!=null&&eventChannel>=0&&eventChannel<choices.length)channels.setSelection(eventChannel);
        Button detect=new Button(activity);detect.setAllCaps(false);detect.setText(R.string.channels_detect);form.addView(detect);
        detect.setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            boolean mode=compatibility.isChecked();clearFields();
            replace(builder().setMessage(R.string.channels_loading).setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,mode);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    Integer observed=current.channels(u,p);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())showForm(u,p,mode,observed,true);});
                }catch(Exception e){failure(e);}
            },"MyICSee-channels").start();
        });
        replace(builder().setMessage(R.string.archive_consent).setView(form).setPositiveButton(R.string.archive_query,null)
            .setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            LocalDate chosen=date;int channel=channels.getSelectedItemPosition();
            if(fromEvent&&eventChannel!=null&&eventChannel!=0&&count==null){channelInfo.setText(R.string.events_archive_detect);return;}
            boolean useCompat=compatibility.isChecked();clearFields();
            replace(builder().setMessage(R.string.archive_loading).setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,useCompat);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripArchiveCatalog result=current.archive(u,p,chosen,channel);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())showResults(chosen,channel,result,u,p,useCompat);});
                }catch(Exception e){failure(e);}
            },"MyICSee-archive").start();
        });
    }
    private void failure(Exception e){
        int error=e instanceof DvripLightingClient.ChannelUnavailable?R.string.channels_changed:
            e instanceof DvripLightingClient.Cooldown?R.string.dvrip_cooldown:
            e instanceof DvripLightingClient.LoginDenied?(((DvripLightingClient.LoginDenied)e).code==205?R.string.dvrip_locked:R.string.dvrip_denied):R.string.archive_failed;
        activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())message(error);});
    }
    private void showResults(LocalDate chosen,int channel,DvripArchiveCatalog result,String u,String p,boolean compat){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        TextView summary=new TextView(activity);summary.setText(chosen+" · "+activity.getString(R.string.channel_number,channel)+"\n"+activity.getString(R.string.archive_count,result.entries().size())+"\n"+
            activity.getString(result.partial()?R.string.archive_partial:R.string.archive_bounded)+"\n"+activity.getString(compat?R.string.archive_play_classic_only:R.string.archive_play_hint));
        form.addView(summary);
        if(!compat){Button clear=new Button(activity);clear.setAllCaps(false);clear.setText(R.string.archive_thumbnail_clear);form.addView(clear);clear.setOnClickListener(v->clearThumbnails());}
        java.util.List<DvripArchiveCatalog.Entry> entries=result.entries();
        ArchiveDayTimeline timeline=new ArchiveDayTimeline(activity,chosen,entries);
        LinearLayout tools=new LinearLayout(activity);tools.setOrientation(LinearLayout.HORIZONTAL);
        int[] labels={R.string.archive_timeline_back,R.string.archive_timeline_zoom_out,R.string.archive_timeline_zoom_in,R.string.archive_timeline_forward};
        for(int i=0;i<labels.length;i++){
            final int action=i;Button tool=new Button(activity);tool.setAllCaps(false);tool.setText(labels[i]);
            tools.addView(tool,new LinearLayout.LayoutParams(0,-2,1));
            tool.setOnClickListener(v->{if(action==0)timeline.page(-1);else if(action==1)timeline.zoom(-1);else if(action==2)timeline.zoom(1);else timeline.page(1);});
        }
        form.addView(tools);
        if(!compat)timeline.setSelection((indices,second)->{
            if(closed||activity.isFinishing()||indices.length==0)return;
            if(indices.length==1){openAt(chosen,channel,entries.get(indices[0]),second,u,p);return;}
            if(overlap!=null)overlap.dismiss();
            String[] options=new String[indices.length];DateTimeFormatter fmt=DateTimeFormatter.ofPattern("HH:mm:ss",Locale.ROOT);
            for(int i=0;i<indices.length;i++){
                DvripArchiveCatalog.Entry e=entries.get(indices[i]);options[i]=e.begin.format(fmt)+" – "+e.end.format(fmt)+" · "+e.codec;
            }
            overlap=builder().setTitle(R.string.archive_timeline_overlap).setItems(options,(d,i)->openAt(chosen,channel,entries.get(indices[i]),second,u,p)).setNegativeButton(android.R.string.cancel,null).create();
            overlap.show();if(overlap.getWindow()!=null)overlap.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        });
        int timelineHeight=Math.round(200*activity.getResources().getDisplayMetrics().density);
        form.addView(timeline,new LinearLayout.LayoutParams(-1,timelineHeight));
        DateTimeFormatter format=DateTimeFormatter.ofPattern("dd.MM HH:mm:ss",Locale.ROOT);
        for(DvripArchiveCatalog.Entry entry:entries){
            TextView row=new TextView(activity);
            String size=entry.bytes==null?activity.getString(R.string.camera_dvrip_unknown):android.text.format.Formatter.formatFileSize(activity,entry.bytes);
            row.setText(entry.begin.format(format)+" – "+entry.end.format(format)+"\n"+entry.codec.toUpperCase(Locale.ROOT)+" · "+size+" · "+activity.getString(R.string.archive_duration,java.time.Duration.between(entry.begin,entry.end).getSeconds()));
            row.setPadding(0,12,0,12);form.addView(row);
            if(!compat){
                ImageView thumb=new ImageView(activity);thumb.setAdjustViewBounds(true);thumb.setMaxHeight(Math.round(180*activity.getResources().getDisplayMetrics().density));thumb.setVisibility(android.view.View.GONE);
                thumb.setContentDescription(activity.getString(R.string.archive_thumbnail_action));form.addView(thumb);
                Button capture=new Button(activity);capture.setAllCaps(false);capture.setText(R.string.archive_thumbnail_action);form.addView(capture);
                capture.setOnClickListener(v->requestThumbnail(chosen,channel,entry,u,p,thumb));
                Button play=new Button(activity);play.setAllCaps(false);play.setText(R.string.archive_choose_fragment);form.addView(play);
                play.setOnClickListener(v->openAt(chosen,channel,entry,-1,u,p));
            }
        }
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        replace(builder().setView(scroll).setPositiveButton(android.R.string.ok,null).create());
    }
    private void openAt(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,int second,String u,String p){
        if(closed||activity.isFinishing())return;
        if(playback!=null)playback.close();if(segment!=null)segment.close();if(exporter!=null)exporter.close();
        java.time.LocalDateTime start=entry.begin.isAfter(day.atStartOfDay())?entry.begin:day.atStartOfDay();
        int initial=second<0?0:(int)Math.max(0,java.time.Duration.between(start,day.atStartOfDay().plusSeconds(second)).getSeconds());
        openSegment(day,channel,entry,initial,u,p);
    }
    private void openSegment(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,int initial,String u,String p){
        if(closed||activity.isFinishing())return;
        segment=new ArchiveSegmentDialog(activity,day,entry,initial,(offset,speed)->{
            if(closed||activity.isFinishing())return;
            playback=new ArchivePlaybackDialog(activity,camera,u,p,channel,day,entry,offset,speed,next->openSegment(day,channel,entry,next,u,p));playback.show();
        },offset->{
            if(closed||activity.isFinishing())return;
            exporter=new ArchiveExportDialog(activity,camera,u,p,channel,day,entry,offset);exporter.show();
        });segment.show();
    }
    private void requestThumbnail(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,String u,String p,ImageView view){
        if(closed||activity.isFinishing())return;
        if(!thumbnails.containsKey(view)&&thumbnails.size()>=ArchiveBrowse.THUMBNAIL_COUNT){
            Toast.makeText(activity,R.string.archive_thumbnail_limit,Toast.LENGTH_SHORT).show();return;
        }
        if(playback!=null)playback.close();if(segment!=null)segment.close();if(exporter!=null)exporter.close();
        exporter=new ArchiveExportDialog(activity,camera,u,p,channel,day,entry,0,bitmap->{
            if(closed||activity.isFinishing()){bitmap.recycle();return;}
            Bitmap old=thumbnails.put(view,bitmap);
            view.setImageBitmap(bitmap);view.setVisibility(android.view.View.VISIBLE);
            if(old!=null)old.recycle();
        });exporter.show();
    }
    private void clearThumbnails(){
        for(java.util.Map.Entry<ImageView,Bitmap> item:thumbnails.entrySet()){
            item.getKey().setImageDrawable(null);item.getKey().setVisibility(android.view.View.GONE);item.getValue().recycle();
        }
        thumbnails.clear();
    }
    private void message(int id){replace(builder().setMessage(id).setPositiveButton(android.R.string.ok,null).create());}
    private void clearFields(){if(user!=null){user.setText("");user=null;}if(password!=null){password.setText("");password=null;}}
    @Override public void close(){closed=true;clearThumbnails();if(exporter!=null){exporter.close();exporter=null;}if(overlap!=null){overlap.dismiss();overlap=null;}if(segment!=null){segment.close();segment=null;}if(playback!=null){playback.close();playback=null;}if(datePicker!=null){datePicker.dismiss();datePicker=null;}clearFields();if(client!=null){client.close();client=null;}
        if(dialog!=null){dialog.setOnDismissListener(null);dialog.dismiss();dialog=null;}}
}
