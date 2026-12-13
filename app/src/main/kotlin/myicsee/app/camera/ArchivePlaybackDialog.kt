package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.Button
import android.widget.SeekBar
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R
import myicsee.core.G711ArchiveAudio
import myicsee.core.ArchiveNavigation
import myicsee.core.ArchiveWorkGate
import myicsee.core.ArchiveVideoAssembler
import myicsee.core.XmArchiveDemuxer
import myicsee.core.XmArchiveUnit
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

/** Temporary classic DVRIP preview of one catalog entry. Credentials never cross an Intent. */
internal class ArchivePlaybackDialog(
    private val activity: Activity,
    private val camera: CameraProfile,
    private val username: String,
    private val password: String,
    private val channel: Int,
    private val day: LocalDate,
    private val entry: DvripArchiveCatalog.Entry,
    private val offset: Int,
    private val speed: Int,
    private val navigation: Navigation
) : AutoCloseable {
    fun interface Navigation { fun selected(offset:Int) }
    private val stopping=AtomicBoolean(false)
    private var workerDone=false
    private var nextOffset:Int?=null
    private var navigationButton:Button?=null
    private val closed = AtomicBoolean(false)
    private val launched = AtomicBoolean(false)
    @Volatile private var client: DvripLightingClient? = null
    private var dialog: AlertDialog? = null
    private var status: TextView? = null
    private var sound: Button? = null
    @Volatile private var audioOutput: ArchiveAudioOutput? = null
    private val audioSeen = AtomicBoolean(false)
    private val audioFinished = AtomicBoolean(false)

    fun show() {
        if (closed.get() || activity.isFinishing) return
        val window=ArchiveNavigation.window(day,entry.begin,entry.end)?:return
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(activity).apply { setText(R.string.archive_play_connecting); layout.addView(this) }
        sound = Button(activity).apply {
            setAllCaps(false);setText(if(speed==1)R.string.archive_audio_wait else R.string.archive_audio_speed);isEnabled=false
            layout.addView(this)
        }
        val audio = ArchiveAudioOutput(activity) { enabled, unavailable ->
            if(!closed.get()&&speed==1)sound?.apply {
                isEnabled=!unavailable && !audioFinished.get() && audioSeen.get()
                setText(if(audioFinished.get()) R.string.archive_audio_off else if(unavailable) R.string.archive_audio_unavailable
                    else if(enabled) R.string.archive_audio_on else R.string.archive_audio_off)
            }
        }
        audioOutput=audio
        sound?.setOnClickListener { if(speed==1&&!closed.get()&&!audioFinished.get())audio.toggle() }
        val position=SeekBar(activity).apply{max=window.seconds-1;progress=offset.coerceIn(0,max);isEnabled=max>0;layout.addView(this)}
        val selection=TextView(activity).also{layout.addView(it)}
        val formatter=java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss",java.util.Locale.ROOT)
        fun updatePosition(){selection.text=activity.getString(R.string.archive_next_position,window.start.plusSeconds(position.progress.toLong()).format(formatter))}
        position.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(view:SeekBar,progress:Int,fromUser:Boolean){updatePosition()}
            override fun onStartTrackingTouch(view:SeekBar){}
            override fun onStopTrackingTouch(view:SeekBar){}
        });updatePosition()
        navigationButton=Button(activity).apply{setAllCaps(false);setText(R.string.archive_select_next);layout.addView(this)
            setOnClickListener{
                if(closed.get()||!stopping.compareAndSet(false,true))return@setOnClickListener
                nextOffset=position.progress;position.isEnabled=false;isEnabled=false
                status?.setText(R.string.archive_switching);audioFinished.set(true);audio.close();client?.close()
                if(workerDone||!launched.get())deliverNavigation()
            }
        }
        val view = SurfaceView(activity).apply { setSecure(true) }
        val height = (220 * activity.resources.displayMetrics.density).toInt()
        layout.addView(view, LinearLayout.LayoutParams(-1,height))
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (closed.get() || stopping.get() || !launched.compareAndSet(false,true)) return
                val surface = holder.surface
                val current = DvripLightingClient(activity,camera,false)
                client = current
                if (closed.get()) { current.close(); return }
                Thread({
                    val lease=ArchiveWorkGate.shared.tryAcquire()
                    try {
                        if(lease==null){post(R.string.archive_work_busy);return@Thread}
                        if(closed.get()||stopping.get())return@Thread
                        val interval = ArchiveNavigation.window(day,entry.begin,entry.end)?.interval(offset) ?: throw IOException("Empty selected interval")
                        val from=interval.start;val until=interval.end
                        ArchiveSurfaceDecoder(surface,{closed.get()||stopping.get()},speed){post(R.string.archive_play_frames)}.use { decoder ->
                            val assembler = ArchiveVideoAssembler()
                            var limit = false
                            var audioSamples = 0L
                            lateinit var demux: XmArchiveDemuxer
                            demux = XmArchiveDemuxer(true) { unit ->
                                if (unit is XmArchiveUnit.Video && !limit && !closed.get()) {
                                    val sample = assembler.assemble(unit)
                                    if (sample != null && !decoder.accept(sample)) { limit = true; demux.stop() }
                                } else if(speed==1 && unit is XmArchiveUnit.Alaw && !limit && !closed.get()
                                    && unit.bytes.size in 1..G711ArchiveAudio.MAX_PACKET && decoder.submittedFrames>0) {
                                    // Cap total accepted audio samples to the preview interval, even for malformed streams.
                                    if(audioSamples+unit.bytes.size <= 60L*G711ArchiveAudio.SAMPLE_RATE) {
                                        audioSamples+=unit.bytes.size
                                        if(audioSeen.compareAndSet(false,true)) activity.runOnUiThread {
                                            if(!closed.get()&&!audioFinished.get())sound?.apply {
                                                isEnabled=true;setText(R.string.archive_audio_off)
                                            }
                                        }
                                        audio.write(unit.bytes)
                                    }
                                }
                            }
                            val end = current.playArchive(username,password,entry,channel,from,until) { bytes ->
                                if (closed.get()||stopping.get()) false else { demux.feed(bytes); !limit && !closed.get()&&!stopping.get() }
                            }
                            if (!closed.get()&&!stopping.get()) {
                                if (end == DvripLightingClient.PlaybackEnd.NATURAL_END) demux.finish()
                                decoder.finish()
                                if (decoder.submittedFrames == 0) throw IOException("No decoded picture")
                                post(if(end==DvripLightingClient.PlaybackEnd.NATURAL_END) R.string.archive_play_end else R.string.archive_play_limit)
                            }
                        }
                    } catch (e: Exception) {
                        val message = when(e) {
                            is DvripLightingClient.Cooldown -> R.string.dvrip_cooldown
                            is DvripLightingClient.LoginDenied -> if(e.code==205) R.string.dvrip_locked else R.string.dvrip_denied
                            is DvripLightingClient.ChannelUnavailable -> R.string.channels_changed
                            else -> R.string.archive_play_failed
                        }
                        post(message)
                    } finally {
                        try{
                            audioFinished.set(true);audio.close()
                            current.close()
                            if(client===current) client=null
                        }finally{
                            lease?.close()
                            activity.runOnUiThread{workerDone=true;if(stopping.get()&&!closed.get())deliverNavigation()}
                        }
                    }
                },"MyICSee-archive-video").start()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) { close() }
        })
        dialog = AlertDialog.Builder(activity).setTitle(R.string.archive_play_title).setView(layout)
            .setNegativeButton(R.string.archive_stop_return,null).create().also { next ->
                next.setOnDismissListener { close() }
                next.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                next.show()
                next.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
    }
    private fun deliverNavigation(){
        val target=nextOffset?:return
        if(closed.get())return
        nextOffset=null;close();navigation.selected(target)
    }
    private fun post(message:Int) {
        activity.runOnUiThread { if(!closed.get()&&!stopping.get()&&!activity.isFinishing)status?.setText(message) }
    }
    override fun close() {
        if(!closed.compareAndSet(false,true))return
        audioFinished.set(true);audioOutput?.close();audioOutput=null
        client?.close(); client=null
        dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null;status=null;sound=null;navigationButton=null;nextOffset=null
    }
}
