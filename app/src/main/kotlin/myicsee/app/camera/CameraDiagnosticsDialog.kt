package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.widget.*
import myicsee.app.R
import myicsee.core.ChannelPolicy

/** One explicit query per group. Typed, freshly verified writes only. */
internal class CameraDiagnosticsDialog(private val activity:Activity,private val camera:CameraProfile):AutoCloseable {
    private var dialog:AlertDialog?=null
    @Volatile private var closed=false
    @Volatile private var client:DvripLightingClient?=null
    private fun builder()=AlertDialog.Builder(activity).setTitle(R.string.diag_title)
    private fun replace(next:AlertDialog){
        if(closed||activity.isFinishing)return
        dialog?.setOnDismissListener(null);dialog?.dismiss()
        dialog=next;next.setOnDismissListener{close()};next.show()
        next.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    private fun groupLabel(group:DvripLightingClient.DiagnosticGroup)=when(group){
        DvripLightingClient.DiagnosticGroup.SYSTEM->R.string.diag_system
        DvripLightingClient.DiagnosticGroup.STORAGE->R.string.diag_storage
        DvripLightingClient.DiagnosticGroup.RECORD->R.string.diag_record
        DvripLightingClient.DiagnosticGroup.IMAGE->R.string.diag_image
        DvripLightingClient.DiagnosticGroup.SPEAKER->R.string.diag_speaker
        DvripLightingClient.DiagnosticGroup.MIC->R.string.diag_mic
        DvripLightingClient.DiagnosticGroup.MIC_ALT->R.string.diag_mic_alt
        DvripLightingClient.DiagnosticGroup.MOTION_TIMING->R.string.diag_motion_timing
        DvripLightingClient.DiagnosticGroup.WHITE_LIGHT->R.string.diag_white_light
    }
    fun show(){
        val groups=DvripLightingClient.DiagnosticGroup.values()
        val form=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        form.addView(TextView(activity).apply{setText(R.string.diag_notice)})
        for(group in groups)form.addView(Button(activity).apply{
            setAllCaps(false);setText(groupLabel(group));setOnClickListener{query(group)}
        })
        replace(builder().setView(ScrollView(activity).apply{addView(form)})
            .setNegativeButton(android.R.string.cancel,null).create())
    }
    private fun query(group:DvripLightingClient.DiagnosticGroup){
        if(closed)return
        replace(builder().setMessage(R.string.camera_dvrip_loading).setNegativeButton(android.R.string.cancel,null).create())
        val current=DvripLightingClient(activity,camera,false);client=current
        Thread({
            try{
                if(closed)return@Thread
                val value=current.inspectDiagnostic(camera.user,camera.password,group)
                activity.runOnUiThread{if(!closed&&!activity.isFinishing)result(group,value)}
            }catch(e:Exception){failure(e)}
            finally{current.close();if(client===current)client=null}
        },"MyICSee-diagnostics").start()
    }
    private fun failure(e:Exception){
        val id=when(e){
            is DvripLightingClient.Cooldown->R.string.dvrip_cooldown
            is DvripLightingClient.LoginDenied->if(e.code==205)R.string.dvrip_locked else R.string.dvrip_denied
            else->R.string.camera_dvrip_failed
        }
        activity.runOnUiThread{if(!closed&&!activity.isFinishing)message(id)}
    }
    private fun message(id:Int){
        replace(builder().setMessage(id).setPositiveButton(R.string.diag_back){_,_->show()}
            .setNegativeButton(android.R.string.cancel,null).create())
        // Override auto-dismiss to keep the replacement dialog alive.
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener{show()}
    }
    private fun result(group:DvripLightingClient.DiagnosticGroup,root:Any?){
        val form=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        fun line(label:Int,value:Any?){
            form.addView(TextView(activity).apply{text=activity.getString(label)+": "+(value?.toString()?:activity.getString(R.string.camera_dvrip_unknown))})
        }
        fun editable(field:DvripSmartField,label:Int){
            val value=field.read(root)
            line(label,value)
            if(value!=null)form.addView(Button(activity).apply{
                setAllCaps(false);text=activity.getString(R.string.diag_edit,activity.getString(label))
                setOnClickListener{edit(field,label,value)}
            })
        }
        val channel=DiagnosticValues.channel(root)
        when(group){
            DvripLightingClient.DiagnosticGroup.SYSTEM->{
                line(R.string.diag_model,DiagnosticValues.safeText(channel,"DeviceModel"))
                line(R.string.diag_firmware,DiagnosticValues.safeText(channel,"SoftWareVersion"))
                line(R.string.diag_hardware,DiagnosticValues.safeText(channel,"HardWareVersion"))
                line(R.string.diag_channels,ChannelPolicy.count(channel?.opt("VideoInChannel"),channel?.opt("DigChannel")))
            }
            DvripLightingClient.DiagnosticGroup.STORAGE->{
                val capacity=DiagnosticValues.storage(root)
                line(R.string.diag_total,capacity?.totalMb)
                line(R.string.diag_free,capacity?.freeMb)
                line(R.string.diag_used,capacity?.let{it.totalMb-it.freeMb})
                form.addView(TextView(activity).apply{setText(R.string.diag_storage_note)})
            }
            DvripLightingClient.DiagnosticGroup.RECORD->{
                val mode=when(channel?.opt("RecordMode")){
                    "ConfigRecord"->R.string.diag_schedule
                    "ManualRecord"->R.string.diag_always
                    "ClosedRecord"->R.string.diag_off
                    else->R.string.camera_dvrip_unknown
                }
                line(R.string.diag_mode,activity.getString(mode))
                editable(DvripSmartField.PRE_RECORD,R.string.diag_prerecord)
                editable(DvripSmartField.FILE_LENGTH,R.string.diag_filelength)
            }
            DvripLightingClient.DiagnosticGroup.IMAGE->{
                for((field,label) in listOf(DvripSmartField.BRIGHTNESS to R.string.diag_brightness,DvripSmartField.CONTRAST to R.string.diag_contrast,DvripSmartField.SATURATION to R.string.diag_saturation,DvripSmartField.HUE to R.string.diag_hue,DvripSmartField.SHARPNESS to R.string.diag_sharpness)){
                    editable(field,label)
                }
                form.addView(TextView(activity).apply{setText(R.string.diag_image_note)})
            }
            DvripLightingClient.DiagnosticGroup.MOTION_TIMING->{
                editable(DvripSmartField.MOTION_RECORD_SECONDS,R.string.diag_alarm_record_seconds)
                editable(DvripSmartField.ALARM_LIGHT_SECONDS,R.string.diag_alarm_light_seconds)
            }
            DvripLightingClient.DiagnosticGroup.WHITE_LIGHT->{
                editable(DvripSmartField.WHITE_BRIGHTNESS,R.string.diag_white_brightness)
                editable(DvripSmartField.WHITE_SECONDS,R.string.diag_white_seconds)
            }
            else->{
                line(R.string.diag_left,DiagnosticValues.number(channel,"LeftVolume",0,100))
                line(R.string.diag_right,DiagnosticValues.number(channel,"RightVolume",0,100))
                if(group==DvripLightingClient.DiagnosticGroup.SPEAKER)editable(DvripSmartField.SPEAKER_VOLUME,R.string.diag_paired_volume)
                if(group==DvripLightingClient.DiagnosticGroup.MIC)editable(DvripSmartField.MIC_VOLUME,R.string.diag_paired_volume)
                form.addView(TextView(activity).apply{setText(if(group==DvripLightingClient.DiagnosticGroup.MIC_ALT)R.string.diag_mic_alt_note else R.string.diag_paired_note)})
            }
        }
        replace(builder().setTitle(groupLabel(group)).setView(ScrollView(activity).apply{addView(form)})
            .setPositiveButton(R.string.diag_back,null).setNegativeButton(android.R.string.cancel,null).create())
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener{show()}
    }
    private fun edit(field:DvripSmartField,label:Int,expected:Int){
        val input=EditText(activity).apply{inputType=InputType.TYPE_CLASS_NUMBER;setSingleLine(true);isSaveEnabled=false
            filters=arrayOf(InputFilter.LengthFilter(3));setText(expected.toString())}
        replace(builder().setMessage(activity.getString(R.string.smart_range,field.min,field.max)).setView(input)
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create())
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener{
            val target=input.text.toString().toIntOrNull()
            if(target==null||!field.valid(target)||target==expected){input.error=activity.getString(R.string.smart_invalid_value);return@setOnClickListener}
            confirm(field,label,expected,target)
        }
    }
    private fun confirm(field:DvripSmartField,label:Int,expected:Int,target:Int){
        replace(builder().setMessage(activity.getString(R.string.smart_change_confirm,activity.getString(label),expected.toString(),target.toString())+"\n"+activity.getString(R.string.diag_write_note))
            .setPositiveButton(android.R.string.ok,null).setNegativeButton(android.R.string.cancel,null).create())
        dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener{
            if(closed)return@setOnClickListener
            replace(builder().setMessage(R.string.camera_dvrip_loading).setNegativeButton(android.R.string.cancel,null).create())
            val current=DvripLightingClient(activity,camera,false);client=current
            Thread({
                try{
                    if(closed)return@Thread
                    val change=current.setSmart(camera.user,camera.password,field,expected,target)
                    val id=when(change){
                        DvripLightingClient.Change.VERIFIED->R.string.smart_verified
                        DvripLightingClient.Change.NOT_SENT->R.string.smart_not_sent
                        else->R.string.smart_uncertain
                    }
                    activity.runOnUiThread{if(!closed&&!activity.isFinishing)message(id)}
                }catch(e:Exception){failure(e)}
                finally{current.close();if(client===current)client=null}
            },"MyICSee-device-settings").start()
        }
    }
    override fun close(){
        closed=true;client?.close();client=null;dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null
    }
}
