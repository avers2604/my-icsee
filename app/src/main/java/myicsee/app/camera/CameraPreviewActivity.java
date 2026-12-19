package myicsee.app.camera;

import myicsee.app.R;
import myicsee.core.ActiveLens;
import myicsee.core.PlaybackBufferPolicy;
import myicsee.core.PreviewLayoutPolicy;
import myicsee.core.PlaybackAdmission;
import myicsee.core.PlaybackKind;
import myicsee.core.TalkAdmission;
import myicsee.core.PreviewSessionEpoch;

import android.app.Activity;
import android.app.AlertDialog;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Context;
import android.net.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import androidx.media3.common.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.rtsp.RtspMediaSource;

/** Foreground preview, up to two RTSP/TCP sources, at most one audible stream. */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
public final class CameraPreviewActivity extends Activity {
    public static final String EXTRA_ID="camera_id";
    public static final String EXTRA_ARCHIVE_DAY="archive_day";
    public static final String EXTRA_ARCHIVE_CHANNEL="archive_channel";
    private java.time.LocalDate initialArchive;
    private Integer initialChannel;
    private final Handler main=new Handler(Looper.getMainLooper());
    private ExoPlayer player,secondPlayer;
    private Player.Listener primaryListener,secondListener;
    private PlaybackAdmission.Lease playbackLease;
    private CameraVideoFrame secondFrame;
    private TextView secondStatus;
    private Button lensToggle,firstSelect,secondSelect,light,ai,recordings;
    private LinearLayout lensControls;
    private final ActiveLens activeLens=new ActiveLens();
    private AlertDialog talkConsent;
    private boolean dual,secondRendered;
    private final Runnable secondTimeout=()->failSecond(R.string.camera_preview_timeout);
    private SurfaceView surface;
    private TextView status;
    private Button retry,pip,control,prev,next,audio,talkButton;
    private boolean audioOn;
    private DvripLightingClient talking;
    private static final int MIC_PERMISSION=71;
    private CameraProfile pendingTalk;
    private LinearLayout grid,gridControls;
    private CameraVideoFrame videoFrame;
    private final java.util.List<CameraProfile> cameras=new java.util.ArrayList<>();
    private int selected,mode=1;
    private final Button[] modeButtons=new Button[3];
    private CameraPtzDialog ptz;
    private CameraQualityDialog qualityDialog;
    private CameraProfile primaryQuality,secondaryQuality;
    private Button quality;
    private DvripLightingDialog lighting;
    private TrackingSheet smart;
    private DvripArchiveDialog archive;
    private CameraEventsDialog events;
    private CameraZoneDialog zoneDialog;
    private CameraDiagnosticsDialog diagnostics;
    private TextView title;
    private LinearLayout layout,buttons,header,controlPanel;
    private LiveLayout.Body body;
    private ScrollView controlScroll;
    private Button focusButton;
    private boolean focusMode;
    private int pad;
    private boolean pipRequested;
    private CameraProfile camera;
    private ConnectivityManager manager;
    private Network network;
    private boolean started,rendered,resumed;
    private final PreviewSessionEpoch networkEpoch=new PreviewSessionEpoch();
    private ConnectivityManager.NetworkCallback callback;
    private final Runnable timeout=()->failPrimary(R.string.camera_preview_timeout);
    private void registerNetworkCallback(){
        if(callback!=null)return;
        manager=getSystemService(ConnectivityManager.class);
        if(manager==null)throw new IllegalStateException("Network service unavailable");
        PreviewSessionEpoch.Ticket ticket=networkEpoch.begin();
        callback=new ConnectivityManager.NetworkCallback(){
            @Override public void onLost(Network n){
                main.post(()->{
                    if(networkEpoch.isCurrent(ticket)&&started&&network!=null&&network.equals(n))
                        stopWith(R.string.camera_preview_network);
                });
            }
            @Override public void onAvailable(Network n){check();}
            @Override public void onCapabilitiesChanged(Network n,NetworkCapabilities caps){check();}
            @Override public void onLinkPropertiesChanged(Network n,LinkProperties props){check();}
            private void check(){
                main.post(()->{
                    if(networkEpoch.isCurrent(ticket)&&started&&network!=null&&
                        !network.equals(CameraReachability.network(CameraPreviewActivity.this,camera)))
                        stopWith(R.string.camera_preview_network);
                });
            }
        };
        manager.registerNetworkCallback(new NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),callback);
    }
    private void unregisterNetworkCallback(){
        networkEpoch.invalidate();
        ConnectivityManager.NetworkCallback old=callback;
        callback=null;
        ConnectivityManager owner=manager;
        manager=null;
        if(old!=null&&owner!=null){
            try{owner.unregisterNetworkCallback(old);}catch(RuntimeException ignored){}
        }
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        if(Build.VERSION.SDK_INT>=33)setRecentsScreenshotEnabled(false);
        getWindow().setDecorFitsSystemWindows(false);
        CameraVault vault=new CameraVault(this);
        String requested=getIntent().getStringExtra(EXTRA_ID);
        for(String id:vault.ids()){CameraProfile p=vault.read(id);if(p!=null)cameras.add(p);}
        selected=-1;
        for(int i=0;i<cameras.size();i++)if(cameras.get(i).id.equals(requested))selected=i;
        if(selected<0){finish();return;}
        camera=cameras.get(selected);
        if(getIntent().hasExtra(EXTRA_ARCHIVE_DAY)){
            long day=getIntent().getLongExtra(EXTRA_ARCHIVE_DAY,-1);
            int channel=getIntent().getIntExtra(EXTRA_ARCHIVE_CHANNEL,-1);
            if(day<0||day>java.time.LocalDate.MAX.toEpochDay()||channel< -1||channel>63){finish();return;}
            initialArchive=java.time.LocalDate.ofEpochDay(day);
            initialChannel=channel<0?null:channel;
        }
        int initial=getIntent().getIntExtra("camera_grid_mode",1);
        mode=CameraGridPolicy.validMode(initial)?initial:1;
        dual=mode==1&&camera.hasSecondLens();
        layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setBackgroundColor(LiveLayout.PAPER);
        pad=Math.round(12*getResources().getDisplayMetrics().density);layout.setPadding(pad,pad,pad,pad);
        header=new LinearLayout(this);header.setOrientation(LinearLayout.HORIZONTAL);header.setGravity(Gravity.CENTER_VERTICAL);layout.addView(header);
        Button back=new Button(this);
        int iconSide=LiveLayout.dp(this,48);
        header.addView(back,new LinearLayout.LayoutParams(iconSide,iconSide));
        PlayerControls.iconButton(back,R.drawable.ic_back,R.string.nav_back);
        back.setOnClickListener(v->{if(ptz!=null)closeControls();else finish();});
        title=new TextView(this);
        title.setTextColor(LiveLayout.TEXT);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL));
        LinearLayout identity=new LinearLayout(this);
        identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPadding(pad*2/3,pad/3,pad*2/3,pad/3);
        header.addView(identity,new LinearLayout.LayoutParams(0,-2,1));
        title.setText(camera.name);title.setTextSize(18);title.setAccessibilityHeading(true);title.setMaxLines(1);title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        identity.addView(title,new LinearLayout.LayoutParams(-1,-2));
        focusButton=new Button(this);focusButton.setAllCaps(false);focusButton.setText(R.string.preview_fullscreen);
        header.addView(focusButton,new LinearLayout.LayoutParams(iconSide,iconSide));
        PlayerControls.iconButton(focusButton,R.drawable.ic_expand,R.string.preview_fullscreen);
        focusButton.setOnClickListener(v->{if(started&&resumed&&!isInPictureInPictureMode()){closeControls();setAudio(false);focusMode=!focusMode;applyFocus();}});
        status=new TextView(this);
        LiveLayout.status(status);
        status.setText(R.string.camera_preview_connecting);
        identity.addView(status,new LinearLayout.LayoutParams(-1,-2));
        header.setPadding(0,0,0,pad/2);
        body=new LiveLayout.Body(this);layout.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        grid=new LinearLayout(this);grid.setOrientation(LinearLayout.VERTICAL);body.addView(grid,new LinearLayout.LayoutParams(-1,0,3));
        controlScroll=new ScrollView(this);controlScroll.setFillViewport(false);body.addView(controlScroll,new LinearLayout.LayoutParams(-1,0,2));
        controlPanel=new LinearLayout(this);controlPanel.setOrientation(LinearLayout.VERTICAL);controlScroll.addView(controlPanel);
        gridControls=new LinearLayout(this);gridControls.setOrientation(LinearLayout.VERTICAL);
        PlayerControls.heading(gridControls,R.string.player_modes);
        LinearLayout modesRow=new LinearLayout(this);modesRow.setOrientation(LinearLayout.HORIZONTAL);gridControls.addView(modesRow);
        int[] modes={1,2,4};
        for(int i=0;i<modes.length;i++){
            int value=modes[i];Button b=new Button(this);b.setText(getString(R.string.camera_grid_mode,value));modeButtons[i]=b;
            modesRow.addView(b,new LinearLayout.LayoutParams(0,-2,1));
            PlayerControls.tile(b,0,0);
            b.setOnClickListener(v->select(selected,value));
        }
        LinearLayout pagesRow=new LinearLayout(this);pagesRow.setOrientation(LinearLayout.HORIZONTAL);gridControls.addView(pagesRow);
        prev=new Button(this);prev.setAllCaps(false);prev.setText(R.string.camera_grid_prev);pagesRow.addView(prev,new LinearLayout.LayoutParams(0,-2,1));
        next=new Button(this);next.setAllCaps(false);next.setText(R.string.camera_grid_next);pagesRow.addView(next,new LinearLayout.LayoutParams(0,-2,1));
        PlayerControls.tile(prev,0,0);
        PlayerControls.tile(next,0,0);
        prev.setOnClickListener(v->page(-1));next.setOnClickListener(v->page(1));
        lensToggle=new Button(this);lensToggle.setAllCaps(false);controlPanel.addView(lensToggle);
        PlayerControls.tile(lensToggle,R.drawable.ic_camera,0);
        lensToggle.setOnClickListener(v->{if(!started||!camera.hasSecondLens()||mode!=1||isInPictureInPictureMode())return;closeControls();release();dual=!dual;buildGrid();open();});
        lensControls=new LinearLayout(this);lensControls.setOrientation(LinearLayout.HORIZONTAL);controlPanel.addView(lensControls);
        firstSelect=new Button(this);firstSelect.setAllCaps(false);firstSelect.setText(R.string.lens_select_first);
        secondSelect=new Button(this);secondSelect.setAllCaps(false);secondSelect.setText(R.string.lens_select_second);
        lensControls.addView(firstSelect,new LinearLayout.LayoutParams(0,-2,1));lensControls.addView(secondSelect,new LinearLayout.LayoutParams(0,-2,1));
        PlayerControls.tile(firstSelect,0,0);
        PlayerControls.tile(secondSelect,0,0);
        firstSelect.setOnClickListener(v->selectLens(0));secondSelect.setOnClickListener(v->selectLens(1));
        buttons=new LinearLayout(this);buttons.setOrientation(LinearLayout.VERTICAL);controlPanel.addView(buttons);
        retry=new Button(this);
        buttons.addView(retry,new LinearLayout.LayoutParams(-1,-2));
        PlayerControls.style(retry,R.drawable.ic_refresh,R.string.camera_preview_retry,true);
        showRetry(false);
        retry.setOnClickListener(v->open());

        control=new Button(this);control.setText(R.string.camera_ptz);
        control.setOnClickListener(v->{CameraProfile target=activeProfile();if(!resumed||!started||target==null||isInPictureInPictureMode())return;closeControls();ptz=new CameraPtzDialog(this,target,controlScroll,controlPanel,this::closeControls,activeLens.allowsDeviceCommands(dual));ptz.show();});
        quality=new Button(this);quality.setAllCaps(false);quality.setText(R.string.quality_title);
        quality.setOnClickListener(v->chooseQuality());
        light=new Button(this);light.setText(R.string.camera_dvrip);
        light.setOnClickListener(v->{if(!resumed||!started||camera==null||!activeLens.allowsDeviceCommands(dual)||isInPictureInPictureMode())return;closeControls();lighting=new DvripLightingDialog(this,camera);lighting.show();});
        ai=new Button(this);ai.setText(R.string.smart_title);
        ai.setOnClickListener(v->{if(!resumed||!started||camera==null||!activeLens.allowsDeviceCommands(dual)||isInPictureInPictureMode())return;closeControls();setAudio(false);smart=new TrackingSheet(this,camera,true);smart.show();});
        recordings=new Button(this);recordings.setText(R.string.player_archive);
        recordings.setOnClickListener(v->{if(!resumed||!started||camera==null||isInPictureInPictureMode())return;closeControls();release();status.setText(R.string.archive_live_paused);showRetry(true);archive=new DvripArchiveDialog(this,camera);archive.show();});
        Button eventButton=new Button(this);eventButton.setText(R.string.events_title);
        eventButton.setOnClickListener(v->{if(!resumed||!started||camera==null||isInPictureInPictureMode())return;closeControls();setAudio(false);events=new CameraEventsDialog(this,camera,(day,channel)->openArchiveFromEvent(day,channel));events.show();});
        Button zones=new Button(this);zones.setAllCaps(false);zones.setText(R.string.zone_title);
        zones.setOnClickListener(v->{
            if(!resumed||!started||camera==null||isInPictureInPictureMode()||pipRequested)return;
            closeControls();setAudio(false);
            zoneDialog=new CameraZoneDialog(this,camera,activeLens.getIndex());zoneDialog.show();
        });
        Button settings=new Button(this);settings.setText(R.string.diag_title);
        settings.setOnClickListener(v->{if(!resumed||!started||camera==null||isInPictureInPictureMode())return;closeControls();diagnostics=new CameraDiagnosticsDialog(this,camera);diagnostics.show();});

        audio=new Button(this);audio.setAllCaps(false);audio.setText(R.string.audio_enable);
        talkButton=new Button(this);talkButton.setAllCaps(false);talkButton.setText(R.string.talk_start);
        audio.setOnClickListener(v->{if(resumed&&started&&activePlayer()!=null&&talking==null&&!isInPictureInPictureMode())setAudio(!audioOn);});
        talkButton.setOnClickListener(v->{if(talking!=null){stopTalk();return;}requestTalk();});
        if(getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)){
            pip=new Button(this);pip.setText(R.string.camera_pip);pip.setEnabled(false);pip.setOnClickListener(v->enterPip());
        }
        PlayerControls.heading(buttons,R.string.player_actions);
        buttons.addView(new LiveLayout.QuickRow(this,control,audio,talkButton,light),new LinearLayout.LayoutParams(-1,-2));
        LiveLayout.quick(control,R.drawable.ic_ptz,R.string.player_ptz,true);
        LiveLayout.quick(audio,R.drawable.ic_audio,R.string.quick_listen,false);
        audio.setContentDescription(getString(R.string.audio_enable));
        LiveLayout.quick(talkButton,R.drawable.ic_mic,R.string.quick_talk,false);
        talkButton.setContentDescription(getString(R.string.talk_start));
        LiveLayout.quick(light,R.drawable.ic_bulb,R.string.quick_light,false);
        PlayerControls.heading(buttons,R.string.player_sections);
        pairControls(recordings,eventButton);
        PlayerControls.heading(buttons,R.string.camera_details);
        pairControls(quality,ai);
        pairControls(zones,settings);
        if(pip!=null)buttons.addView(pip,new LinearLayout.LayoutParams(-1,-2));
        controlPanel.addView(gridControls);
        PlayerControls.tile(quality,R.drawable.ic_quality,R.string.player_quality);
        PlayerControls.tile(recordings,R.drawable.ic_archive,R.string.player_archive);
        PlayerControls.tile(eventButton,R.drawable.ic_events,R.string.my_events);
        PlayerControls.tile(ai,R.drawable.ic_person,R.string.player_ai);
        PlayerControls.tile(settings,R.drawable.ic_settings,R.string.player_settings);
        LiveLayout.fitLabel(settings,R.string.player_settings,R.string.player_diagnostics_short);
        PlayerControls.tile(zones,R.drawable.ic_zone,R.string.player_zone_short);
        zones.setContentDescription(getString(R.string.player_zones));
        if(pip!=null)PlayerControls.tile(pip,R.drawable.ic_pip,R.string.player_pip);
        buildGrid();setContentView(layout);applyBodyLayout(getResources().getConfiguration());
        layout.setOnApplyWindowInsetsListener((view,insets)->{
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            int p=isInPictureInPictureMode()||focusMode?0:pad;
            layout.setPadding(bars.left+p,bars.top+p,bars.right+p,bars.bottom+p);
            return insets;
        });
        layout.requestApplyInsets();
    }
    private void showRetry(boolean enabled){
        retry.setEnabled(enabled);
        retry.setVisibility(enabled ? View.VISIBLE : View.GONE);
    }
    private void pairControls(Button first,Button second){
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        buttons.addView(row,new LinearLayout.LayoutParams(-1,-2));
        row.addView(first,new LinearLayout.LayoutParams(0,-2,1));
        if(second!=null)row.addView(second,new LinearLayout.LayoutParams(0,-2,1));
    }
    private void applyBodyLayout(android.content.res.Configuration config){
        boolean wide=PreviewLayoutPolicy.sideBySide(config.screenWidthDp,config.screenHeightDp)&&!isInPictureInPictureMode();
        body.setOrientation(wide?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
        body.single(!dual&&mode==1);
        int videoWeight=dual||mode==4?3:2;
        grid.setLayoutParams(wide?new LinearLayout.LayoutParams(0,-1,3):new LinearLayout.LayoutParams(-1,0,videoWeight));
        controlScroll.setLayoutParams(wide?new LinearLayout.LayoutParams(0,-1,2):new LinearLayout.LayoutParams(-1,0,3));
    }
    private void updateSystemBars(){
        WindowInsetsController controller=getWindow().getInsetsController();
        if(controller==null)return;
        if(PreviewLayoutPolicy.immersive(focusMode,isInPictureInPictureMode(),resumed)){
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsets.Type.systemBars());
        }else controller.show(WindowInsets.Type.systemBars());
        if(layout!=null)layout.requestApplyInsets();
    }
    private void applyFocus(){
        boolean pipMode=isInPictureInPictureMode();
        header.setVisibility(pipMode?View.GONE:View.VISIBLE);
        status.setVisibility(pipMode?View.GONE:View.VISIBLE);
        boolean show=PreviewLayoutPolicy.controls(focusMode,pipMode);
        boolean reveal=show&&controlScroll.getVisibility()!=View.VISIBLE;
        controlScroll.animate().cancel();controlScroll.setAlpha(1f);
        controlScroll.setVisibility(show?View.VISIBLE:View.GONE);
        if(reveal&&resumed&&android.animation.ValueAnimator.areAnimatorsEnabled()){
            controlScroll.setAlpha(0f);controlScroll.animate().alpha(1f).setDuration(150L).start();
        }
        gridControls.setVisibility(pipMode||focusMode||cameras.size()<2?View.GONE:View.VISIBLE);
        lensToggle.setVisibility(!pipMode&&!focusMode&&mode==1&&camera.hasSecondLens()?View.VISIBLE:View.GONE);
        focusButton.setContentDescription(getString(focusMode?R.string.preview_exit_fullscreen:R.string.preview_fullscreen));
        focusButton.setSelected(focusMode);
        refreshLensControls();updateSystemBars();
    }
    private void page(int delta){
        int target=CameraGridPolicy.pageTarget(cameras.size(),selected,mode,delta);
        if(target>=0)select(target,mode);
    }
    private void select(int index,int nextMode){
        if(!started||isInPictureInPictureMode()||pipRequested||CameraGridPolicy.pageStart(cameras.size(),index,nextMode)<0||
            (index==selected&&mode==nextMode))return;
        closeControls();
        release(); // detach/release before creating the next surface or decoder
        selected=index;mode=nextMode;camera=cameras.get(index);primaryQuality=null;secondaryQuality=null;dual=mode==1&&camera.hasSecondLens();
        buildGrid();open();
    }
    private void buildGrid(){
        applyBodyLayout(getResources().getConfiguration());
        controlScroll.scrollTo(0,0);
        gridControls.setVisibility(cameras.size()>1?View.VISIBLE:View.GONE);
        grid.removeAllViews();secondFrame=null;secondStatus=null;activeLens.reset();secondRendered=false;
        refreshLensControls();
        lensToggle.setVisibility(!focusMode&&mode==1&&camera.hasSecondLens()?View.VISIBLE:View.GONE);
        lensToggle.setText(dual?R.string.single_lens:R.string.dual_lens);
        title.setText(camera.name);
        int[] modes={1,2,4};
        for(int i=0;i<modes.length;i++){
            modeButtons[i].setSelected(mode==modes[i]);
            modeButtons[i].setEnabled(mode!=modes[i]);
        }
        prev.setEnabled(CameraGridPolicy.pageTarget(cameras.size(),selected,mode,-1)>=0);
        next.setEnabled(CameraGridPolicy.pageTarget(cameras.size(),selected,mode,1)>=0);
        if(pip!=null){pip.setVisibility(mode==1&&!dual?View.VISIBLE:View.GONE);pip.setEnabled(false);}
        if(dual&&mode==1){
            TextView firstLabel=new TextView(this);firstLabel.setText(R.string.lens_first_label);grid.addView(firstLabel);
            videoFrame=new CameraVideoFrame(this);surface=videoFrame.surface;grid.addView(videoFrame,new LinearLayout.LayoutParams(-1,0,1));
            secondStatus=new TextView(this);secondStatus.setText(R.string.second_lens_optional);grid.addView(secondStatus);
            secondFrame=new CameraVideoFrame(this);grid.addView(secondFrame,new LinearLayout.LayoutParams(-1,0,1));
            showRetry(false);return;
        }
        int columns=mode==1?1:2,rows=mode==4?2:1;
        for(int r=0;r<rows;r++){
            LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.HORIZONTAL);
            grid.addView(row,new LinearLayout.LayoutParams(-1,0,1));
            for(int c=0;c<columns;c++){
                int index=CameraGridPolicy.cell(cameras.size(),selected,mode,r*columns+c);
                LinearLayout tile=new LinearLayout(this);tile.setOrientation(LinearLayout.VERTICAL);tile.setBackgroundColor(0xff131d2a);
                LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,-1,1);
                int gap=mode==1?0:Math.max(1,pad/3);params.setMargins(gap,gap,gap,gap);row.addView(tile,params);
                if(index==selected){
                    videoFrame=new CameraVideoFrame(this);surface=videoFrame.surface;
                    tile.addView(videoFrame,new LinearLayout.LayoutParams(-1,0,1));
                }else if(index>=0){
                    Button choose=new Button(this);choose.setAllCaps(false);
                    choose.setText(getString(R.string.camera_grid_inactive,cameras.get(index).name));
                    tile.addView(choose,new LinearLayout.LayoutParams(-1,-1));
                    PlayerControls.tile(choose,0,0);
                    choose.setOnClickListener(v->select(index,mode));
                }else{
                    TextView empty=new TextView(this);empty.setText(R.string.camera_grid_empty);empty.setGravity(Gravity.CENTER);
                    tile.addView(empty,new LinearLayout.LayoutParams(-1,-1));
                }
            }
        }
        showRetry(false);
    }
    private boolean returning;
    private Network resumeNetwork;

    @Override protected void onStart(){
        super.onStart();started=true;
        if(camera==null||isFinishing()||initialArchive!=null)return;
        if(returning){
            Network expected=resumeNetwork;
            resumeNetwork=null;
            // Do not retry a failed login or play on a newly joined LAN.
            if(expected==null){showRetry(true);return;}
            if(!expected.equals(CameraReachability.network(this,camera))){
                stopWith(R.string.camera_preview_network);
                return;
            }
            network=expected;
        }
        open();
    }
    private void open(){
        if(!started||camera==null)return;
        if(playbackLease==null){
            playbackLease=PlaybackAdmission.shared.tryAcquire(PlaybackKind.FULLSCREEN);
            if(playbackLease==null){
                status.setText(R.string.playback_resources_busy);showRetry(true);
                return;
            }
        }
        Network currentNetwork=CameraReachability.network(this,camera);
        if(currentNetwork==null||(network!=null&&!network.equals(currentNetwork))){stopWith(R.string.camera_preview_network);return;}
        network=currentNetwork;
        try{
            registerNetworkCallback();
            if(player==null)openPrimary();
            if(dual&&secondFrame!=null&&secondPlayer==null&&network!=null)openSecond();
        }catch(RuntimeException failure){stopWith(R.string.camera_preview_failed);}
    }
    private CameraProfile playbackProfile(int lens){
        return lens==1?(secondaryQuality==null?camera.secondLens():secondaryQuality):(primaryQuality==null?camera:primaryQuality);
    }
    private void openPrimary(){
        if(!started||playbackLease==null)return;
        CameraProfile playback=playbackProfile(0);
        String uri=CameraStreamPolicy.playbackUri(playback);
        if(uri==null||network==null||!network.equals(CameraReachability.network(this,playback))){failPrimary(uri==null?R.string.camera_preview_credentials:R.string.camera_preview_network);return;}
        showRetry(false);rendered=false;status.setText(R.string.camera_preview_connecting);
        try{
            ExoPlayer current=Media3LiveFactory.player(this,dual?2:1,false);
            player=current;current.setVideoSurfaceView(surface);refreshLensControls();
            current.setVolume(0f);
            current.setTrackSelectionParameters(current.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build());
            primaryListener=new Player.Listener(){
                @Override public void onTracksChanged(Tracks tracks){
                    if(activePlayer()==current&&audioOn&&!tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)){
                        setAudio(false);Toast.makeText(CameraPreviewActivity.this,R.string.audio_unavailable,Toast.LENGTH_SHORT).show();
                    }
                }
                @Override public void onRenderedFirstFrame(){
                    if(player!=current||!started)return;
                    rendered=true;main.removeCallbacks(timeout);status.setText(R.string.audio_preview_live);refreshLensControls();if(pip!=null)pip.setEnabled(mode==1&&!dual);
                }
                @Override public void onVideoSizeChanged(VideoSize size){
                    if(player==current&&videoFrame!=null)videoFrame.videoSize(size.width,size.height,size.pixelWidthHeightRatio);
                }
                @Override public void onPlaybackStateChanged(int state){
                    if(player!=current||!started)return;
                    if(state==Player.STATE_ENDED){failPrimary(R.string.camera_preview_failed);return;}
                    if(state==Player.STATE_BUFFERING&&rendered){
                        status.setText(R.string.camera_preview_connecting);main.removeCallbacks(timeout);main.postDelayed(timeout,12000);
                    }else if(state==Player.STATE_READY&&rendered){
                        main.removeCallbacks(timeout);status.setText(R.string.audio_preview_live);
                    }
                }
                @Override public void onPlayerError(PlaybackException error){
                    if(player==current)failPrimary(R.string.camera_preview_failed);
                }
            };
            current.addListener(primaryListener);
            if(player!=current)return;
            RtspMediaSource source=Media3LiveFactory.source(this,network,playback);
            current.setMediaSource(source);
            if(player!=current)return;
            main.postDelayed(timeout,15000);
            current.prepare();
            if(player==current)current.play();
        }catch(RuntimeException failure){failPrimary(R.string.camera_preview_failed);}
    }
    private void openSecond(){
        if(!started||playbackLease==null)return;
        if(player!=null)showRetry(false);
        CameraProfile secondary=playbackProfile(1);
        if(secondary==null||secondFrame==null||network==null||!network.equals(CameraReachability.network(this,secondary))){failSecond(R.string.camera_preview_network);return;}
        String uri=CameraStreamPolicy.playbackUri(secondary);
        if(uri==null){failSecond(R.string.camera_preview_credentials);return;}
        try{
            ExoPlayer current=Media3LiveFactory.player(this,dual?2:1,false);
            secondPlayer=current;secondRendered=false;current.setVideoSurfaceView(secondFrame.surface);
            current.setVolume(0f);
            current.setTrackSelectionParameters(current.getTrackSelectionParameters().buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build());
            secondListener=new Player.Listener(){
                @Override public void onTracksChanged(Tracks tracks){
                    if(activePlayer()==current&&audioOn&&!tracks.isTypeSupported(C.TRACK_TYPE_AUDIO)){
                        setAudio(false);Toast.makeText(CameraPreviewActivity.this,R.string.audio_unavailable,Toast.LENGTH_SHORT).show();
                    }
                }
                @Override public void onRenderedFirstFrame(){
                    if(secondPlayer!=current)return;
                    secondRendered=true;main.removeCallbacks(secondTimeout);secondStatus.setText(R.string.second_lens_live);refreshLensControls();
                }
                @Override public void onVideoSizeChanged(VideoSize size){
                    if(secondPlayer==current&&secondFrame!=null)secondFrame.videoSize(size.width,size.height,size.pixelWidthHeightRatio);
                }
                @Override public void onPlaybackStateChanged(int state){
                    if(secondPlayer!=current)return;
                    if(state==Player.STATE_ENDED){failSecond(R.string.camera_preview_failed);return;}
                    if(state==Player.STATE_BUFFERING){main.removeCallbacks(secondTimeout);main.postDelayed(secondTimeout,15000);}
                    else if(state==Player.STATE_READY&&secondRendered){main.removeCallbacks(secondTimeout);secondStatus.setText(R.string.second_lens_live);}
                }
                @Override public void onPlayerError(PlaybackException error){if(secondPlayer==current)failSecond(R.string.camera_preview_failed);}
            };
            current.addListener(secondListener);
            if(secondPlayer!=current)return;
            current.setMediaSource(Media3LiveFactory.source(this,network,secondary));
            if(secondPlayer!=current)return;
            secondStatus.setText(R.string.camera_preview_connecting);main.postDelayed(secondTimeout,15000);
            current.prepare();
            if(secondPlayer==current)current.play();
        }catch(RuntimeException failure){failSecond(R.string.camera_preview_failed);}
    }
    private void releaseSecond(){
        if(secondFrame!=null)secondFrame.resetAnalysisVideo();
        main.removeCallbacks(secondTimeout);
        ExoPlayer old=secondPlayer;Player.Listener events=secondListener;
        secondPlayer=null;secondListener=null;
        releasePlayer(old,events,secondFrame==null?null:secondFrame.surface);
    }
    private void failSecond(int message){
        if(activeLens.getIndex()==1){closeControls();setAudio(false);activeLens.reset();}
        releaseSecond();secondRendered=false;refreshLensControls();
        showRetry(started);
        if(secondStatus!=null)secondStatus.setText(getString(R.string.second_lens_failed,getString(message)));
    }
    private CameraProfile activeProfile(){return activeLens.getIndex()==1?camera.secondLens():camera;}
    private ExoPlayer activePlayer(){return activeLens.getIndex()==1?secondPlayer:player;}
    private void refreshLensControls(){
        if(lensControls==null||camera==null)return;
        boolean visible=dual&&mode==1&&!focusMode&&!isInPictureInPictureMode();
        lensControls.setVisibility(visible?View.VISIBLE:View.GONE);
        firstSelect.setEnabled(visible&&activeLens.getIndex()!=0);
        secondSelect.setEnabled(visible&&secondRendered&&secondPlayer!=null&&activeLens.getIndex()!=1);
        firstSelect.setSelected(activeLens.getIndex()==0);secondSelect.setSelected(activeLens.getIndex()==1);
        firstSelect.setText(activeLens.getIndex()==0?R.string.lens_first_active:R.string.lens_select_first);
        secondSelect.setText(activeLens.getIndex()==1?R.string.lens_second_active:R.string.lens_select_second);
        boolean device=activeLens.allowsDeviceCommands(dual);
        light.setEnabled(device);ai.setEnabled(device);recordings.setEnabled(true);talkButton.setEnabled(device);
        light.setContentDescription(getString(dual?R.string.player_lens_light:R.string.player_light));
        ai.setText(dual?R.string.player_lens_ai:R.string.player_ai);
        recordings.setText(R.string.player_archive);
        CameraProfile target=activeProfile();
        quality.setEnabled(target!=null&&target.hasOnvif()&&talking==null);
        control.setVisibility(target!=null&&(target.hasOnvif()||device)?View.VISIBLE:View.GONE);
        audio.setEnabled(talking==null&&activePlayer()!=null);
    }
    private void chooseQuality(){
        if(!started||!resumed||camera==null||isInPictureInPictureMode()||pipRequested)return;
        final CameraProfile owner=camera,anchor=activeProfile();
        final int lens=activeLens.getIndex();
        if(anchor==null||!anchor.hasOnvif())return;
        closeControls();setAudio(false);
        String expected=lens==1?owner.secondSource:owner.firstSource;
        qualityDialog=new CameraQualityDialog(this,anchor,playbackProfile(lens),expected,result->{
            if(!started||!resumed||camera!=owner||activeLens.getIndex()!=lens||isInPictureInPictureMode())return;
            qualityDialog=null;
            CameraProfile other=lens==0?(owner.hasSecondLens()?playbackProfile(1):null):playbackProfile(0);
            if(other!=null&&other.endpoint.equals(result.endpoint)){
                Toast.makeText(this,R.string.quality_failed,Toast.LENGTH_SHORT).show();return;
            }
            if(network==null||!network.equals(CameraReachability.network(this,result))){
                Toast.makeText(this,R.string.camera_preview_network,Toast.LENGTH_SHORT).show();return;
            }
            setAudio(false);
            if(lens==0){primaryQuality=result;releasePrimary();openPrimary();}
            else{secondaryQuality=result;releaseSecond();secondRendered=false;openSecond();}
            refreshLensControls();
        });
        qualityDialog.show();
    }
    private void selectLens(int next){
        if(!started||!resumed||isInPictureInPictureMode()||!dual||mode!=1||next==activeLens.getIndex())return;
        if(next==1&&(!secondRendered||secondPlayer==null))return;
        closeControls();setAudio(false);
        if(activeLens.select(next,true)){
            clearAnalysisOverlays();refreshLensControls();
        }
    }
    private void applyAudio(ExoPlayer current,boolean enabled){
        if(current==null)return;
        current.setVolume(0f);
        current.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),enabled);
        current.setTrackSelectionParameters(current.getTrackSelectionParameters().buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,!enabled).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build());
        if(enabled)current.setVolume(1f);
    }
    private void setAudio(boolean enabled){
        ExoPlayer selected=activePlayer();
        // Mute both before enabling the chosen source. Callbacks see audio disabled during transition.
        audioOn=false;applyAudio(player,false);applyAudio(secondPlayer,false);
        audioOn=enabled&&selected!=null;
        if(audioOn)applyAudio(selected,true);
        if(audio!=null){
            audio.setSelected(audioOn);
            audio.setText(audioOn?R.string.audio_disable:R.string.quick_listen);
            audio.setContentDescription(getString(audioOn?R.string.audio_disable:R.string.audio_enable));
        }
    }
    private void requestTalk(){
        if(!started||!resumed||camera==null||!activeLens.allowsDeviceCommands(dual)||isInPictureInPictureMode()||pipRequested||isFinishing())return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            pendingTalk=camera;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC_PERMISSION);return;
        }
        CameraProfile requested=camera;
        talkConsent=new AlertDialog.Builder(this).setTitle(R.string.talk_start).setMessage(R.string.talk_consent)
            .setPositiveButton(android.R.string.ok,(di,w)->{if(camera==requested&&activeLens.allowsDeviceCommands(dual))startTalk();})
            .setNegativeButton(android.R.string.cancel,null).create();talkConsent.show();
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(code,permissions,grants);
        if(code!=MIC_PERMISSION)return;
        CameraProfile pending=pendingTalk;
        pendingTalk=null;
        if(pending==null||pending!=camera||!started||isFinishing())return;
        if(grants.length!=1||grants[0]!=PackageManager.PERMISSION_GRANTED){
            status.setText(R.string.talk_denied);return;
        }
        // The permission result alone never starts transmission. Still ask for explicit talk consent.
        main.post(()->{if(camera==pending&&resumed&&started&&talking==null&&talkConsent==null
            &&checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)requestTalk();});
    }
    private void startTalk(){
        if(!started||!resumed||!activeLens.allowsDeviceCommands(dual)||isInPictureInPictureMode()||pipRequested||isFinishing()||talking!=null||
            checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return;
        closeControls();setAudio(false);
        TalkAdmission.Lease lease=TalkAdmission.shared.tryAcquire();
        if(lease==null){status.setText(R.string.playback_resources_busy);return;}
        CameraProfile chosen=camera;
        DvripLightingClient current;
        try{current=new DvripLightingClient(this,chosen,false);}
        catch(RuntimeException failure){lease.close();status.setText(R.string.talk_failed);return;}
        talking=current;
        try{
            talkButton.setSelected(true);talkButton.setText(R.string.talk_stop);talkButton.setContentDescription(getString(R.string.talk_stop));audio.setEnabled(false);status.setText(R.string.talk_connecting);
            new Thread(()->{
                int count=0;boolean failed=false;
                try{CameraProfile access=CameraVault.controlLogin(this,chosen);count=current.talk(access.user,access.password,()->runOnUiThread(()->{
                    if(talking==current)status.setText(R.string.talk_recording);
                }));}catch(Exception e){failed=true;}
                finally{
                    try{current.close();}finally{lease.close();}
                }
                final int packets=count;final boolean error=failed;
                runOnUiThread(()->{
                    if(talking!=current)return;
                    stopTalk();
                    if(error&&DvripFeedback.watch(status,chosen.host()))return;
                    status.setText(error||packets==0?R.string.talk_failed:R.string.talk_sent);
                });
            },"MyICSee-talk").start();
        }catch(RuntimeException failure){
            try{stopTalk();}finally{lease.close();}
            status.setText(R.string.talk_failed);
        }
    }
    private void stopTalk(){
        DvripLightingClient previous=talking;talking=null;
        if(previous!=null){
            try{previous.close();}catch(RuntimeException ignored){}
            if(status!=null)status.setText(R.string.talk_stopped);
        }
        // The worker, not the UI cancellation, releases the microphone admission.
        if(talkButton!=null){talkButton.setSelected(false);talkButton.setText(R.string.quick_talk);talkButton.setContentDescription(getString(R.string.talk_start));}
        if(audio!=null)audio.setEnabled(activePlayer()!=null);
    }

    private void openArchiveFromEvent(java.time.LocalDate day,Integer channel){
        if(!resumed||!started||camera==null||isInPictureInPictureMode())return;
        closeControls();release();status.setText(R.string.archive_live_paused);showRetry(true);
        archive=new DvripArchiveDialog(this,camera,day,channel);archive.show();
    }
    private void closeControls(){
        if(zoneDialog!=null){zoneDialog.close();zoneDialog=null;}
        if(qualityDialog!=null){qualityDialog.close();qualityDialog=null;}
        if(talkConsent!=null){talkConsent.dismiss();talkConsent=null;}
        stopTalk();
        if(ptz!=null){ptz.close();ptz=null;}
        if(lighting!=null){lighting.close();lighting=null;}
        if(smart!=null){smart.close();smart=null;}
        if(archive!=null){archive.close();archive=null;}
        if(events!=null){events.close();events=null;}
        if(diagnostics!=null){diagnostics.close();diagnostics=null;}
    }
    private void stopWith(int message){
        closeControls();
        release();if(status!=null)status.setText(message);if(retry!=null)showRetry(started);if(pip!=null)pip.setEnabled(false);
        if(isInPictureInPictureMode())finish();
    }
    private void release(){
        unregisterNetworkCallback();
        try{stopTalk();}catch(RuntimeException ignored){}
        try{setAudio(false);}catch(RuntimeException ignored){}
        releaseSecond();releasePrimary();network=null;
        if(playbackLease!=null){playbackLease.close();playbackLease=null;}
        secondRendered=false;activeLens.reset();refreshLensControls();
    }
    private void releasePrimary(){
        if(videoFrame!=null)videoFrame.resetAnalysisVideo();
        main.removeCallbacks(timeout);rendered=false;
        ExoPlayer old=player;Player.Listener events=primaryListener;
        player=null;primaryListener=null;
        releasePlayer(old,events,surface);
    }
    private void releasePlayer(ExoPlayer old,Player.Listener events,SurfaceView view){
        if(old==null)return;
        if(events!=null)try{old.removeListener(events);}catch(RuntimeException ignored){}
        if(view!=null)try{old.clearVideoSurfaceView(view);}catch(RuntimeException ignored){}
        try{old.release();}catch(RuntimeException ignored){}
    }
    private void failPrimary(int message){
        if(!dual){stopWith(message);return;}
        if(activeLens.getIndex()==0){closeControls();setAudio(false);}
        releasePrimary();
        if(status!=null)status.setText(message);
        if(retry!=null)showRetry(started);
        if(pip!=null)pip.setEnabled(false);
        refreshLensControls();
    }
    private void enterPip(){
        if(!PreviewLayoutPolicy.canEnterPip(mode,dual,started&&resumed&&!isFinishing(),rendered&&player!=null,pipRequested||isInPictureInPictureMode()))return;
        closeControls();setAudio(false);
        try{
            androidx.media3.common.VideoSize size=player.getVideoSize();
            android.util.Rational ratio=new android.util.Rational(16,9);
            if(size.width>0&&size.height>0){
                double aspect=(double)size.width*size.pixelWidthHeightRatio/size.height;
                if(aspect>=1/2.39&&aspect<=2.39)ratio=new android.util.Rational((int)Math.round(aspect*1000),1000);
            }
            pipRequested=true;
            android.app.PictureInPictureParams.Builder params=new android.app.PictureInPictureParams.Builder().setAspectRatio(ratio);
            if(Build.VERSION.SDK_INT>=31)params.setAutoEnterEnabled(false);
            if(Build.VERSION.SDK_INT>=33)params.setTitle(getString(R.string.camera_title));
            boolean entered=enterPictureInPictureMode(params.build());
            if(!entered){pipRequested=false;status.setText(R.string.camera_pip_unavailable);}
        }catch(RuntimeException denied){pipRequested=false;status.setText(R.string.camera_pip_unavailable);}
    }
    @Override public void onPictureInPictureModeChanged(boolean inPip,android.content.res.Configuration config){
        super.onPictureInPictureModeChanged(inPip,config);pipRequested=false;
        if(layout==null)return;
        focusMode=false;applyBodyLayout(config);applyFocus();
        layout.requestApplyInsets();
        closeControls();setAudio(false);
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);if(body!=null){applyBodyLayout(config);updateSystemBars();}
    }
    @Override public void onWindowFocusChanged(boolean hasFocus){super.onWindowFocusChanged(hasFocus);if(!hasFocus&&ptz!=null)ptz.focusLost();if(hasFocus&&layout!=null)updateSystemBars();}
    @Override public void onBackPressed(){if(ptz!=null){closeControls();return;}if(focusMode&&!isInPictureInPictureMode()){focusMode=false;applyFocus();}else super.onBackPressed();}
    @Override protected void onResume(){
        super.onResume();resumed=true;
        if(layout!=null)updateSystemBars();
        if(initialArchive!=null&&started&&!isFinishing()){
            java.time.LocalDate day=initialArchive;
            initialArchive=null;
            if(CameraObservationService.Companion.getActiveCameraId()!=null){
                status.setText(R.string.feed_conflict);showRetry(true);
            }else openArchiveFromEvent(day,initialChannel);
        }
    }
    private void clearAnalysisOverlays(){
        if(videoFrame!=null)videoFrame.clearAnalysisOverlay();
        if(secondFrame!=null)secondFrame.clearAnalysisOverlay();
    }
    @Override protected void onPause(){
        clearAnalysisOverlays();
        resumed=false;closeControls();setAudio(false);
        if(controlScroll!=null){controlScroll.animate().cancel();controlScroll.setAlpha(1f);}
        if(layout!=null)updateSystemBars();
        super.onPause();
    }
    @Override protected void onStop(){
        returning=true;
        resumeNetwork=rendered&&player!=null&&(!dual||secondRendered)?network:null;
        started=false;pendingTalk=null;
        release();
        if(pip!=null)pip.setEnabled(false);
        if(status!=null&&resumeNetwork==null&&retry!=null&&!retry.isEnabled()){
            status.setText(R.string.camera_preview_paused);
        }
        super.onStop();
    }
}
