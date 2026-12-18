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
import myicsee.core.ArchiveUiPolicy;
import myicsee.core.ThumbnailRequestGate;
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
    private final ThumbnailRequestGate thumbnailRequests=new ThumbnailRequestGate();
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
    void show(){showForm(camera.user,camera.password,false,null,false,0);}
    private void showForm(String initialUser,String initialPassword,boolean compat,Integer count,boolean checked,int preferredChannel){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        if(fromEvent){TextView hint=new TextView(activity);hint.setText(eventChannel==null?activity.getString(R.string.events_archive_note):
            activity.getString(R.string.event_channel_note,activity.getString(R.string.events_archive_note),activity.getString(R.string.channel_number,eventChannel)));form.addView(hint);}
        user=field(form,R.string.camera_user,false,initialUser);password=field(form,R.string.camera_password,true,initialPassword);
        LinearLayout dateRow=new LinearLayout(activity);dateRow.setOrientation(LinearLayout.HORIZONTAL);form.addView(dateRow);
        Button earlier=new Button(activity);earlier.setText("‹");earlier.setContentDescription(activity.getString(R.string.archive_previous_day));
        Button pick=new Button(activity);pick.setAllCaps(false);pick.setText(date.toString());
        Button later=new Button(activity);later.setText("›");later.setContentDescription(activity.getString(R.string.archive_next_day));
        dateRow.addView(earlier);dateRow.addView(pick,new LinearLayout.LayoutParams(0,-2,1));dateRow.addView(later);
        earlier.setOnClickListener(v->{date=ArchiveUiPolicy.shiftDay(date,-1);pick.setText(date.toString());});
        later.setOnClickListener(v->{date=ArchiveUiPolicy.shiftDay(date,1);pick.setText(date.toString());});
        Button today=new Button(activity);today.setAllCaps(false);today.setText(R.string.archive_today);form.addView(today);
        today.setOnClickListener(v->{date=LocalDate.now();pick.setText(date.toString());});
        pick.setOnClickListener(v->{
            datePicker=new DatePickerDialog(activity,(view,y,m,d)->{
                if(!closed){if(y>=1970&&y<=9999){date=LocalDate.of(y,m+1,d);pick.setText(date.toString());}}
            },date.getYear(),date.getMonthValue()-1,date.getDayOfMonth());
            datePicker.show();
        });
        CheckBox compatibility=new CheckBox(activity);compatibility.setText(R.string.dvrip_compat_mode);compatibility.setChecked(compat);form.addView(compatibility);
        TextView channelInfo=new TextView(activity);channelInfo.setText(count!=null?activity.getString(R.string.channels_reported,count):activity.getString(checked?R.string.channels_unknown:R.string.channels_hint));form.addView(channelInfo);
        Spinner channels=new Spinner(activity);String[] choices=new String[count==null?1:count];
        for(int i=0;i<choices.length;i++)choices[i]=activity.getString(R.string.channel_number,i);
        ArrayAdapter<String> adapter=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_item,choices);adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);channels.setAdapter(adapter);form.addView(channels);
        if(eventChannel!=null&&eventChannel>=0&&eventChannel<choices.length)channels.setSelection(eventChannel);
        else if(preferredChannel>=0&&preferredChannel<choices.length)channels.setSelection(preferredChannel);
        Button detect=new Button(activity);detect.setAllCaps(false);detect.setText(R.string.channels_detect);form.addView(detect);
        detect.setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            boolean mode=compatibility.isChecked();int preferred=channels.getSelectedItemPosition();clearFields();
            replace(builder().setMessage(R.string.channels_loading).setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,mode);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    Integer observed=current.channels(u,p);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())showForm(u,p,mode,observed,true,preferred);});
                }catch(Exception e){failure(e);}
            },"MyICSee-channels").start();
        });
        ScrollView inputScroll=new ScrollView(activity);inputScroll.addView(form);
        replace(builder().setMessage(R.string.archive_consent).setView(inputScroll).setPositiveButton(R.string.archive_query,null)
            .setNegativeButton(android.R.string.cancel,null).create());
        if(dialog==null)return;
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(closed)return;
            String u=user.getText().toString(),p=password.getText().toString();
            if(u.isEmpty()||!OnvifMediaCodec.credential(u)||!OnvifMediaCodec.credential(p)){user.setError(activity.getString(R.string.camera_invalid));return;}
            LocalDate chosen=date;int channel=channels.getSelectedItemPosition();
            if(fromEvent&&eventChannel!=null&&eventChannel!=0&&count==null){channelInfo.setText(R.string.events_archive_detect);return;}
            if(fromEvent&&!ArchiveUiPolicy.eventChannelMatches(eventChannel,channel)){channelInfo.setText(R.string.archive_event_channel_mismatch);return;}
            boolean useCompat=compatibility.isChecked();clearFields();
            replace(builder().setMessage(R.string.archive_loading).setNegativeButton(android.R.string.cancel,null).create());
            DvripLightingClient current=new DvripLightingClient(activity,camera,useCompat);client=current;
            new Thread(()->{
                try{
                    if(closed)return;
                    DvripArchiveCatalog result=current.archive(u,p,chosen,channel);
                    activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())showResults(chosen,channel,result,u,p,useCompat,count);});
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
    private void showResults(LocalDate chosen,int channel,DvripArchiveCatalog result,String u,String p,boolean compat,Integer count){
        LinearLayout form=new LinearLayout(activity);form.setOrientation(LinearLayout.VERTICAL);
        TextView summary=new TextView(activity);summary.setText(activity.getString(R.string.archive_summary,
            chosen,activity.getString(R.string.channel_number,channel),activity.getString(R.string.archive_count,result.entries().size()),
            activity.getString(result.partial()?R.string.archive_partial:R.string.archive_bounded),activity.getString(compat?R.string.archive_play_classic_only:R.string.archive_play_hint)));
        form.addView(summary);
        Button changeDay=new Button(activity);changeDay.setAllCaps(false);changeDay.setText(R.string.archive_change_day);form.addView(changeDay);
        changeDay.setOnClickListener(v->{if(closed)return;clearThumbnails();date=chosen;showForm(u,p,compat,count,count!=null,channel);});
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
        LinearLayout pager=new LinearLayout(activity);pager.setOrientation(LinearLayout.HORIZONTAL);form.addView(pager);
        Button previousPage=new Button(activity);previousPage.setText("‹");previousPage.setContentDescription(activity.getString(R.string.archive_previous_page));pager.addView(previousPage);
        TextView pageInfo=new TextView(activity);pageInfo.setGravity(android.view.Gravity.CENTER);pager.addView(pageInfo,new LinearLayout.LayoutParams(0,-2,1));
        Button nextPage=new Button(activity);nextPage.setText("›");nextPage.setContentDescription(activity.getString(R.string.archive_next_page));pager.addView(nextPage);
        LinearLayout rows=new LinearLayout(activity);rows.setOrientation(LinearLayout.VERTICAL);form.addView(rows);
        int[] page={0};int pages=ArchiveUiPolicy.pages(entries.size());
        Runnable render=()->{
            clearThumbnails();rows.removeAllViews();
            pageInfo.setText(activity.getString(R.string.archive_page,page[0]+1,pages));
            previousPage.setEnabled(page[0]>0);nextPage.setEnabled(page[0]+1<pages);
            for(int index:ArchiveUiPolicy.indices(entries.size(),page[0])){
            DvripArchiveCatalog.Entry entry=entries.get(index);
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);
            int pad=Math.round(12*activity.getResources().getDisplayMetrics().density);
            card.setPadding(pad,pad,pad,pad);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();bg.setColor(0xff22303e);bg.setCornerRadius(pad);
            card.setBackground(bg);
            LinearLayout.LayoutParams cardParams=new LinearLayout.LayoutParams(-1,-2);cardParams.bottomMargin=pad;rows.addView(card,cardParams);
            TextView row=new TextView(activity);
            String size=entry.bytes==null?activity.getString(R.string.camera_dvrip_unknown):android.text.format.Formatter.formatFileSize(activity,entry.bytes);
            row.setText(activity.getString(R.string.archive_entry_details,entry.begin.format(format),entry.end.format(format),
                entry.codec.toUpperCase(Locale.ROOT),size,activity.getString(R.string.archive_duration,java.time.Duration.between(entry.begin,entry.end).getSeconds())));
            row.setPadding(0,0,0,pad);row.setTextColor(0xffe2e9f2);card.addView(row);
            if(!compat){
                ImageView thumb=new ImageView(activity);thumb.setAdjustViewBounds(true);thumb.setMaxHeight(Math.round(180*activity.getResources().getDisplayMetrics().density));thumb.setVisibility(android.view.View.GONE);
                thumb.setContentDescription(activity.getString(R.string.archive_thumbnail_action));card.addView(thumb);
                Button capture=new Button(activity);capture.setAllCaps(false);capture.setText(R.string.archive_thumbnail_action);card.addView(capture);
                capture.setOnClickListener(v->requestThumbnail(chosen,channel,entry,u,p,thumb));
                Button play=new Button(activity);play.setAllCaps(false);play.setText(R.string.archive_choose_fragment);card.addView(play);
                play.setOnClickListener(v->openAt(chosen,channel,entry,-1,u,p));
            }
            }
        };
        previousPage.setOnClickListener(v->{if(page[0]>0){page[0]--;render.run();}});
        nextPage.setOnClickListener(v->{if(page[0]+1<pages){page[0]++;render.run();}});
        render.run();
        ScrollView scroll=new ScrollView(activity);scroll.addView(form);
        replace(builder().setView(scroll).setPositiveButton(android.R.string.ok,null).create());
    }
    private void openAt(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,int second,String u,String p){
        if(closed||activity.isFinishing())return;
        thumbnailRequests.invalidate();
        if(playback!=null)playback.close();if(segment!=null)segment.close();if(exporter!=null)exporter.close();
        java.time.LocalDateTime start=entry.begin.isAfter(day.atStartOfDay())?entry.begin:day.atStartOfDay();
        int initial=second<0?0:(int)Math.max(0,java.time.Duration.between(start,day.atStartOfDay().plusSeconds(second)).getSeconds());
        openSegment(day,channel,entry,initial,u,p);
    }
    private void openSegment(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,int initial,String u,String p){
        if(closed||activity.isFinishing())return;
        segment=new ArchiveSegmentDialog(activity,day,entry,initial,(offset,speed)->{
            if(closed||activity.isFinishing())return;
            playback=new ArchivePlaybackDialog(activity,new ArchiveSource(camera,u,p,channel,day,entry),offset,speed,next->openSegment(day,channel,entry,next,u,p));playback.show();
        },offset->{
            if(closed||activity.isFinishing())return;
            exporter=new ArchiveExportDialog(activity,new ArchiveSource(camera,u,p,channel,day,entry),offset);exporter.show();
        });segment.show();
    }
    private void requestThumbnail(LocalDate day,int channel,DvripArchiveCatalog.Entry entry,String u,String p,ImageView view){
        if(closed||activity.isFinishing())return;
        if(!thumbnails.containsKey(view)&&thumbnails.size()>=ArchiveBrowse.THUMBNAIL_COUNT){
            Toast.makeText(activity,R.string.archive_thumbnail_limit,Toast.LENGTH_SHORT).show();return;
        }
        thumbnailRequests.invalidate();
        if(playback!=null)playback.close();if(segment!=null)segment.close();if(exporter!=null)exporter.close();
        ThumbnailRequestGate.Ticket ticket=thumbnailRequests.begin();
        exporter=new ArchiveExportDialog(activity,new ArchiveSource(camera,u,p,channel,day,entry),0,bitmap->{
            if(!thumbnailRequests.complete(ticket)||closed||activity.isFinishing()||
                bitmap.getAllocationByteCount()>ArchiveBrowse.THUMBNAIL_ALLOCATION_BYTES||
                (!thumbnails.containsKey(view)&&thumbnails.size()>=ArchiveBrowse.THUMBNAIL_COUNT)){
                bitmap.recycle();return;
            }
            Bitmap old=thumbnails.put(view,bitmap);
            view.setImageBitmap(bitmap);view.setVisibility(android.view.View.VISIBLE);
            if(old!=null)old.recycle();
        });exporter.show();
    }
    private void clearThumbnails(){
        if(thumbnailRequests.invalidate()&&exporter!=null){exporter.close();exporter=null;}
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
