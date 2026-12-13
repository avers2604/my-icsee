package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.*
import myicsee.app.R
import myicsee.core.AlarmHistory
import myicsee.core.ObservationPolicy
import java.time.LocalDate
import java.time.ZoneId
import myicsee.core.AlarmEvent
import myicsee.core.AlarmJournal
import myicsee.core.AlarmKind
import myicsee.core.AlarmPolicy
import java.text.DateFormat
import java.util.Date

/** Explicit foreground observation; no persistent media or background security guarantee. */
internal class CameraEventsDialog(private val activity:Activity,private val camera:CameraProfile,private val archiveSelection:ArchiveSelection):AutoCloseable {
    fun interface ArchiveSelection { fun selected(day:LocalDate,channel:Int?) }
    private var archiveChoice:AlertDialog?=null
    private var backgroundButton:Button?=null
    private var archiveButton:Button?=null
    private val journal=AlarmJournal()
    private val notifications=CameraEventNotifications(activity)
    @Volatile private var saved:List<AlarmEvent> = emptyList()
    @Volatile private var persist=true
    private var filterKind:AlarmKind?=null
    private var filterChannel:Int?=null
    private var duration=30
    private var systemAlerts=false
    private var storage:TextView?=null
    private var clearButton:Button?=null
    private var clearConsent:AlertDialog?=null
    private val main=Handler(Looper.getMainLooper())
    @Volatile private var closed=false
    @Volatile private var stopping=false
    @Volatile private var client:DvripLightingClient?=null
    private var dialog:AlertDialog?=null
    private var status:TextView?=null
    private var history:TextView?=null
    private var button:Button?=null
    @Volatile private var policy=AlarmPolicy.OFF
    private var lastToast=-5000L
    private var refreshPending=false
    private val refresh=Runnable{refreshPending=false;render()}
    private val backgroundRefresh=object:Runnable{override fun run(){if(!closed){refreshBackground();main.postDelayed(this,1000)}}}
    fun show(){
        if(closed||activity.isFinishing)return
        val form=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        form.addView(TextView(activity).apply{setText(R.string.events_notice)})
        val choices=Spinner(activity)
        val labels=listOf(R.string.events_off,R.string.events_human_only,R.string.events_all).map{activity.getString(it)}
        choices.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,labels)
        choices.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){
                policy=AlarmPolicy.entries.getOrElse(position){AlarmPolicy.OFF}
            }
            override fun onNothingSelected(parent:AdapterView<*>?){policy=AlarmPolicy.OFF}
        }
        form.addView(choices)
        val durations=Spinner(activity)
        durations.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,listOf(30,120,300).map{activity.getString(R.string.events_duration,it)})
        durations.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){duration=listOf(30,120,300).getOrElse(position){30}}
            override fun onNothingSelected(parent:AdapterView<*>?){duration=30}
        }
        form.addView(durations)
        form.addView(CheckBox(activity).apply{
            setText(R.string.events_system_alerts)
            setOnCheckedChangeListener{_,checked->systemAlerts=checked}
        })
        form.addView(Button(activity).apply{setAllCaps(false);setText(R.string.events_permission);setOnClickListener{notifications.request(activity)}})
        form.addView(TextView(activity).apply{setText(R.string.events_bg_note)})
        backgroundButton=Button(activity).apply{setAllCaps(false);setText(R.string.events_bg_start);form.addView(this)
            setOnClickListener{
                if(closed||client!=null)return@setOnClickListener
                if(CameraObservationService.activeCameraId!=null){CameraObservationService.stop(activity);refreshBackground()}
                else if(CameraObservationService.launch(activity,camera.id,policy)){
                    Toast.makeText(activity,R.string.events_bg_requested,Toast.LENGTH_SHORT).show();close()
                }else Toast.makeText(activity,R.string.events_bg_unavailable,Toast.LENGTH_LONG).show()
            }}
        form.addView(Button(activity).apply{setAllCaps(false);setText(R.string.events_reload)
            setOnClickListener{if(client==null)reloadHistory()}})
        val kinds=Spinner(activity)
        kinds.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,listOf(R.string.events_filter_all,R.string.events_human,R.string.events_motion,R.string.events_other).map{activity.getString(it)})
        kinds.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){filterKind=AlarmKind.entries.getOrNull(position-1);render()}
            override fun onNothingSelected(parent:AdapterView<*>?){filterKind=null;render()}
        }
        form.addView(kinds)
        val channels=Spinner(activity)
        val channelLabels=listOf(activity.getString(R.string.events_filter_all_channels),activity.getString(R.string.events_unknown_channel))+(0..63).map{activity.getString(R.string.channel_number,it)}
        channels.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,channelLabels)
        channels.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onItemSelected(parent:AdapterView<*>?,view:android.view.View?,position:Int,id:Long){filterChannel=if(position==0)null else position-2;render()}
            override fun onNothingSelected(parent:AdapterView<*>?){filterChannel=null;render()}
        }
        form.addView(channels)
        storage=TextView(activity).apply{setText(R.string.events_history_notice);form.addView(this)}
        clearButton=Button(activity).apply{setAllCaps(false);setText(R.string.events_clear);form.addView(this)
            setOnClickListener{
                if(client==null&&!closed&&CameraObservationService.activeCameraId==null){
                    clearConsent=AlertDialog.Builder(activity).setMessage(R.string.events_clear_confirm)
                        .setNegativeButton(android.R.string.cancel,null)
                        .setPositiveButton(android.R.string.ok){_,_->if(client==null&&!closed&&CameraObservationService.activeCameraId==null){
                            if(CameraEventStore.delete(activity,camera.id)){saved=emptyList();persist=true;storage?.setText(R.string.events_history_notice);render()}
                            else storage?.setText(R.string.events_storage_failed)
                        }}.create().also{it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)}
                }
            }}
        reloadHistory()
        status=TextView(activity).apply{setText(R.string.events_idle);form.addView(this)}
        button=Button(activity).apply{
            setAllCaps(false);setText(R.string.events_start);form.addView(this)
            setOnClickListener{if(client==null)start()else stop()}
        }
        archiveButton=Button(activity).apply{setAllCaps(false);setText(R.string.events_archive);form.addView(this);setOnClickListener{chooseArchive()}}
        history=TextView(activity).apply{setText(R.string.events_empty)}
        render()
        val scroll=ScrollView(activity).apply{addView(history)}
        form.addView(scroll,LinearLayout.LayoutParams(-1,(240*activity.resources.displayMetrics.density).toInt()))
        dialog=AlertDialog.Builder(activity).setTitle(R.string.events_title).setView(ScrollView(activity).apply{addView(form)})
            .setNegativeButton(android.R.string.cancel,null).create().also{
                it.setOnDismissListener{close()};it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        refreshBackground();main.postDelayed(backgroundRefresh,1000)
    }
    private fun reloadHistory(){
        val loaded=CameraEventStore.load(activity,camera.id)
        persist=loaded!=null;saved=loaded?:emptyList()
        storage?.setText(if(persist)R.string.events_history_notice else R.string.events_storage_failed)
        render()
    }
    private fun refreshBackground(){
        val active=CameraObservationService.activeCameraId!=null
        backgroundButton?.apply{isEnabled=client==null;setText(if(active)R.string.events_bg_stop else R.string.events_bg_start)}
        if(client==null)button?.isEnabled=!active
        clearButton?.isEnabled=!active&&client==null
        archiveButton?.isEnabled=!active&&client==null
    }
    private fun chooseArchive(){
        if(closed||client!=null||CameraObservationService.activeCameraId!=null)return
        val entries=AlarmHistory.filter(AlarmHistory.retain(saved,System.currentTimeMillis()),filterKind,filterChannel).take(100)
        if(entries.isEmpty()){Toast.makeText(activity,R.string.events_empty,Toast.LENGTH_SHORT).show();return}
        val date=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.MEDIUM)
        val labels=entries.map{date.format(Date(it.receivedAtMs))+" · "+kind(it)+" · "+(it.channel?.let{c->activity.getString(R.string.channel_number,c)}?:activity.getString(R.string.events_unknown_channel))}
        archiveChoice?.dismiss()
        archiveChoice=AlertDialog.Builder(activity).setTitle(R.string.events_archive)
            .setItems(labels.toTypedArray()){_,index->
                if(!closed&&client==null&&CameraObservationService.activeCameraId==null){
                    val event=entries[index]
                    val day=ObservationPolicy.archiveDay(event.receivedAtMs,ZoneId.systemDefault())
                    if(day!=null){
                        archiveChoice=AlertDialog.Builder(activity).setMessage(R.string.events_archive_note)
                            .setNegativeButton(android.R.string.cancel,null)
                            .setPositiveButton(android.R.string.ok){_,_->if(!closed&&client==null&&CameraObservationService.activeCameraId==null)archiveSelection.selected(day,event.channel)}
                            .create().also{it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)}
                    }
                }
            }.setNegativeButton(android.R.string.cancel,null).create().also{it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)}
    }
    private fun start(){
        if(closed||client!=null||activity.isFinishing||CameraObservationService.activeCameraId!=null)return
        stopping=false
        val current=DvripLightingClient(activity,camera,false)
        val selectedDuration=duration
        clearButton?.isEnabled=false
        client=current;refreshBackground();status?.setText(R.string.events_connecting);button?.setText(R.string.events_stop)
        Thread({
            var message=R.string.events_finished
            try{
                current.monitorAlarms(camera.user,camera.password,selectedDuration,object:DvripLightingClient.AlarmListener{
                    override fun ready(){main.post{if(!closed&&!stopping&&client===current)status?.setText(R.string.events_monitoring)}}
                    override fun event(channel:Int?,code:String?,status:String){
                        if(closed||stopping||client!==current)return
                        val event=journal.record(channel,code,status,SystemClock.elapsedRealtime(),System.currentTimeMillis())?:return
                        val next=if(persist)CameraEventStore.append(activity,camera.id,event)else null
                        if(next==null){persist=false;saved=AlarmHistory.retain(listOf(event)+saved,System.currentTimeMillis())}
                        else saved=next
                        main.post{
                            if(closed||stopping||client!==current)return@post
                            if(!persist)storage?.setText(R.string.events_storage_failed)
                            if(!refreshPending){refreshPending=true;main.postDelayed(refresh,200)}
                            val now=SystemClock.elapsedRealtime()
                            if(event.active&&policy.allows(event.kind)&&now-lastToast>=5000){
                                lastToast=now
                                if(!systemAlerts||!notifications.post())Toast.makeText(activity,kind(event),Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                })
            }catch(e:Exception){
                message=when(e){
                    is DvripLightingClient.Cooldown->R.string.dvrip_cooldown
                    is DvripLightingClient.LoginDenied->if(e.code==205)R.string.dvrip_locked else R.string.dvrip_denied
                    else->R.string.events_failed
                }
            }finally{
                current.close()
                val result=message
                main.post{
                    if(!closed&&client===current){
                        client=null;status?.setText(if(stopping)R.string.events_idle else result)
                        stopping=false;button?.setText(R.string.events_start);button?.isEnabled=true;clearButton?.isEnabled=true;refreshBackground();render()
                    }
                }
            }
        },"MyICSee-events").start()
    }
    private fun stop(){stopping=true;button?.isEnabled=false;client?.close()}
    private fun kind(event:AlarmEvent)=activity.getString(when(event.kind){
        AlarmKind.HUMAN->R.string.events_human
        AlarmKind.MOTION->R.string.events_motion
        AlarmKind.OTHER->R.string.events_other
    })
    private fun render(){
        if(closed)return
        val date=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.MEDIUM)
        val lines=AlarmHistory.filter(AlarmHistory.retain(saved,System.currentTimeMillis()),filterKind,filterChannel).map{event->
            val channel=event.channel?.let{activity.getString(R.string.channel_number,it)}?:activity.getString(R.string.events_unknown_channel)
            date.format(Date(event.receivedAtMs))+" · "+channel+" · "+kind(event)+" · "+
                activity.getString(if(event.active)R.string.events_begin else R.string.events_end)
        }
        history?.text=if(lines.isEmpty())activity.getString(R.string.events_empty)else lines.joinToString("\n\n")
    }
    override fun close(){
        if(closed)return
        closed=true;stopping=true;client?.close();client=null;main.removeCallbacks(refresh);main.removeCallbacks(backgroundRefresh)
        clearConsent?.dismiss();clearConsent=null;archiveChoice?.dismiss();archiveChoice=null;backgroundButton=null;archiveButton=null
        dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null;status=null;history=null;button=null;storage=null;clearButton=null
    }
}
