package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.*
import myicsee.app.R
import myicsee.core.AlarmEvent
import myicsee.core.AlarmJournal
import myicsee.core.AlarmKind
import myicsee.core.AlarmPolicy
import java.text.DateFormat
import java.util.Date

/** Explicit foreground observation; no persistent media or background security guarantee. */
internal class CameraEventsDialog(private val activity:Activity,private val camera:CameraProfile):AutoCloseable {
    private val journal=AlarmJournal()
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
        status=TextView(activity).apply{setText(R.string.events_idle);form.addView(this)}
        button=Button(activity).apply{
            setAllCaps(false);setText(R.string.events_start);form.addView(this)
            setOnClickListener{if(client==null)start()else stop()}
        }
        history=TextView(activity).apply{setText(R.string.events_empty)}
        val scroll=ScrollView(activity).apply{addView(history)}
        form.addView(scroll,LinearLayout.LayoutParams(-1,(240*activity.resources.displayMetrics.density).toInt()))
        dialog=AlertDialog.Builder(activity).setTitle(R.string.events_title).setView(form)
            .setNegativeButton(android.R.string.cancel,null).create().also{
                it.setOnDismissListener{close()};it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
    }
    private fun start(){
        if(closed||client!=null||activity.isFinishing)return
        stopping=false
        val current=DvripLightingClient(activity,camera,false)
        client=current;status?.setText(R.string.events_connecting);button?.setText(R.string.events_stop)
        Thread({
            var message=R.string.events_finished
            try{
                current.monitorAlarms(camera.user,camera.password,object:DvripLightingClient.AlarmListener{
                    override fun ready(){main.post{if(!closed&&!stopping&&client===current)status?.setText(R.string.events_monitoring)}}
                    override fun event(channel:Int?,code:String?,status:String){
                        if(closed||stopping||client!==current)return
                        val event=journal.record(channel,code,status,SystemClock.elapsedRealtime(),System.currentTimeMillis())?:return
                        main.post{
                            if(closed||stopping||client!==current)return@post
                            if(!refreshPending){refreshPending=true;main.postDelayed(refresh,200)}
                            val now=SystemClock.elapsedRealtime()
                            if(event.active&&policy.allows(event.kind)&&now-lastToast>=5000){
                                lastToast=now;Toast.makeText(activity,kind(event),Toast.LENGTH_SHORT).show()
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
                        stopping=false;button?.setText(R.string.events_start);button?.isEnabled=true;render()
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
        val lines=journal.snapshot().map{event->
            val channel=event.channel?.let{activity.getString(R.string.channel_number,it)}?:activity.getString(R.string.events_unknown_channel)
            date.format(Date(event.receivedAtMs))+" · "+channel+" · "+kind(event)+" · "+
                activity.getString(if(event.active)R.string.events_begin else R.string.events_end)
        }
        history?.text=if(lines.isEmpty())activity.getString(R.string.events_empty)else lines.joinToString("\n\n")
    }
    override fun close(){
        if(closed)return
        closed=true;stopping=true;client?.close();client=null;main.removeCallbacks(refresh)
        dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null;status=null;history=null;button=null
    }
}
