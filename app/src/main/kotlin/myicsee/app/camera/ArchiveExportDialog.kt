package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Environment
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R
import myicsee.core.ArchiveBrowse
import myicsee.core.ArchiveWorkGate
import myicsee.core.ArchiveStaging
import myicsee.core.ArchiveExportGate
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchiveVideoAssembler
import myicsee.core.XmArchiveDemuxer
import myicsee.core.XmArchiveUnit
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/** Explicit foreground export; private staging file, verified MP4, pending MediaStore publication. */
internal class ArchiveExportDialog @JvmOverloads constructor(
    private val activity:Activity,
    private val camera:CameraProfile,
    private val username:String,
    private val password:String,
    private val channel:Int,
    private val day:LocalDate,
    private val entry:DvripArchiveCatalog.Entry,
    private val offset:Int,
    private val thumbnailOnly:Thumbnail?=null
):AutoCloseable{
    fun interface Thumbnail { fun received(bitmap:Bitmap) }
    private val closed=AtomicBoolean(false)
    @Volatile private var client:DvripLightingClient?=null
    private var dialog:AlertDialog?=null
    private var status:TextView?=null
    private var image:ImageView?=null
    private var bitmap:Bitmap?=null

    fun show(){
        if(closed.get()||activity.isFinishing)return
        val form=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        status=TextView(activity).also{it.setText(if(thumbnailOnly==null)R.string.archive_export_running else R.string.archive_thumbnail_loading);form.addView(it)}
        image=ImageView(activity).apply{
            adjustViewBounds=true
            maxHeight=(180*resources.displayMetrics.density).toInt()
            form.addView(this)
        }
        dialog=AlertDialog.Builder(activity).setTitle(if(thumbnailOnly==null)R.string.archive_export_title else R.string.archive_thumbnail_action).setView(form)
            .setNegativeButton(android.R.string.cancel,null).create().also{
                it.setOnDismissListener{close()};it.show();it.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        val current=DvripLightingClient(activity,camera,false)
        client=current
        Thread({run(current)},"MyICSee-export").start()
    }

    private fun checkActive(){if(closed.get())throw IOException("Export cancelled")}
    private fun run(current:DvripLightingClient){
        var temporary:File?=null
        val lease=ArchiveWorkGate.shared.tryAcquire()
        try{
            if(lease==null){activity.runOnUiThread{if(!closed.get()&&!activity.isFinishing)status?.setText(R.string.archive_work_busy)};return}
            checkActive()
            ArchiveStaging.prune(activity.cacheDir,System.currentTimeMillis())
            checkActive()
            val interval=ArchiveNavigation.window(day,entry.begin,entry.end)?.interval(offset,if(thumbnailOnly==null)60 else ArchiveBrowse.THUMBNAIL_SECONDS)?:throw IOException("Missing interval")
            val file=File.createTempFile(if(thumbnailOnly==null)"myicsee_export_" else "myicsee_thumb_",".mp4",activity.cacheDir)
            temporary=file
            val gate=ArchiveExportGate(interval.start,interval.end)
            val assembler=ArchiveVideoAssembler()
            val frames=ArchiveMp4Writer(file).use{writer->
                var boundary=false
                lateinit var demux:XmArchiveDemuxer
                demux=XmArchiveDemuxer(true){unit->
                    checkActive()
                    if(unit is XmArchiveUnit.Video&&!boundary){
                        val sample=assembler.assemble(unit)
                        if(sample!=null){
                            when(val result=gate.offer(sample.cameraTime,sample.key,sample.codec,sample.width,sample.height,sample.fps,sample.configurationChanged)){
                                ArchiveExportGate.Decision.Drop->Unit
                                ArchiveExportGate.Decision.End->{boundary=true;demux.stop()}
                                is ArchiveExportGate.Decision.Write->writer.write(sample,result.ptsUs)
                            }
                        }
                    }
                }
                var received=0L
                val completion=current.playArchive(username,password,entry,channel,interval.start,interval.end){bytes->
                    checkActive();received+=bytes.size
                    if(thumbnailOnly!=null&&received>ArchiveBrowse.THUMBNAIL_BYTES)throw IOException("Thumbnail transfer limit")
                    demux.feed(bytes);!boundary
                }
                checkActive()
                if(completion==DvripLightingClient.PlaybackEnd.NATURAL_END)demux.finish()
                else require(boundary&&completion==DvripLightingClient.PlaybackEnd.CONSUMER_STOP){"Incomplete archive transfer"}
                require(gate.hasVideo&&writer.frames>0)
                writer.finish();writer.frames
            }
            ArchiveMp4Writer.validate(file,frames,::checkActive)
            checkActive()
            if(thumbnailOnly==null)publish(file)
            val thumbnail=if(!closed.get())thumbnail(file)else null
            if(thumbnailOnly!=null&&thumbnail==null)throw IOException("No thumbnail")
            current.close();client=null
            if(file.delete())temporary=null
            if(temporary==null)lease.close()
            activity.runOnUiThread{
                if(closed.get()||activity.isFinishing){thumbnail?.recycle();return@runOnUiThread}
                if(thumbnailOnly!=null){
                    checkNotNull(thumbnail)
                    thumbnailOnly.received(thumbnail)
                    close()
                    return@runOnUiThread
                }
                status?.setText(R.string.archive_export_done)
                bitmap=thumbnail;image?.setImageBitmap(thumbnail)
                dialog?.getButton(AlertDialog.BUTTON_NEGATIVE)?.setText(android.R.string.ok)
            }
        }catch(e:Exception){
            val message=when(e){
                is DvripLightingClient.Cooldown->R.string.dvrip_cooldown
                is DvripLightingClient.LoginDenied->if(e.code==205)R.string.dvrip_locked else R.string.dvrip_denied
                is DvripLightingClient.ChannelUnavailable->R.string.channels_changed
                else->if(thumbnailOnly==null)R.string.archive_export_failed else R.string.archive_thumbnail_failed
            }
            activity.runOnUiThread{if(!closed.get()&&!activity.isFinishing)status?.setText(message)}
        }finally{
            try{current.close();client=null;temporary?.delete()}finally{lease?.close()}
        }
    }

    private fun publish(file:File){
        checkActive()
        val resolver=activity.contentResolver
        val values=ContentValues().apply{
            put(MediaStore.Video.Media.DISPLAY_NAME,"MyICSee_"+UUID.randomUUID()+".mp4")
            put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH,Environment.DIRECTORY_MOVIES+"/My iCSee")
            put(MediaStore.Video.Media.IS_PENDING,1)
        }
        val uri=resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),values)
            ?:throw IOException("Cannot create gallery entry")
        var published=false
        try{
            val output=resolver.openOutputStream(uri,"w")?:throw IOException("Gallery unavailable")
            output.use{out->file.inputStream().use{input->
                val buffer=ByteArray(65536)
                while(true){checkActive();val n=input.read(buffer);if(n<0)break;out.write(buffer,0,n)}
                out.flush()
            }}
            checkActive()
            require(resolver.update(uri,ContentValues().apply{put(MediaStore.Video.Media.IS_PENDING,0)},null,null)==1)
            checkActive()
            published=true
        }finally{
            if(!published)runCatching{resolver.delete(uri,null,null)}
        }
    }

    private fun thumbnail(file:File):Bitmap?{
        val retriever=MediaMetadataRetriever()
        return try{
            retriever.setDataSource(file.absolutePath)
            retriever.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,320,180)?.let{frame->
                if(frame.width in 1..320 && frame.height in 1..180 &&
                    frame.allocationByteCount in 1..ArchiveBrowse.THUMBNAIL_ALLOCATION_BYTES)frame
                else{frame.recycle();null}
            }
        }catch(e:Exception){null}finally{runCatching{retriever.release()}}
    }
    override fun close(){
        if(!closed.compareAndSet(false,true))return
        client?.close();client=null
        image?.setImageDrawable(null);bitmap?.recycle();bitmap=null
        dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null;status=null;image=null
    }
}
