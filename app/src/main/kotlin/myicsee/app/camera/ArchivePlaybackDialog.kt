package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import myicsee.app.R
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
    private val entry: DvripArchiveCatalog.Entry
) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    private val launched = AtomicBoolean(false)
    @Volatile private var client: DvripLightingClient? = null
    private var dialog: AlertDialog? = null
    private var status: TextView? = null

    fun show() {
        if (closed.get() || activity.isFinishing) return
        val layout = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        status = TextView(activity).apply { setText(R.string.archive_play_connecting); layout.addView(this) }
        val view = SurfaceView(activity).apply { setSecure(true) }
        val height = (220 * activity.resources.displayMetrics.density).toInt()
        layout.addView(view, LinearLayout.LayoutParams(-1,height))
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                if (closed.get() || !launched.compareAndSet(false,true)) return
                val surface = holder.surface
                val current = DvripLightingClient(activity,camera,false)
                client = current
                if (closed.get()) { current.close(); return }
                Thread({
                    try {
                        val from = maxOf(entry.begin,day.atStartOfDay())
                        val until = minOf(entry.end,day.plusDays(1).atStartOfDay(),from.plusSeconds(60))
                        if (until <= from) throw IOException("Empty selected interval")
                        ArchiveSurfaceDecoder(surface,{closed.get()}){post(R.string.archive_play_frames)}.use { decoder ->
                            val assembler = ArchiveVideoAssembler()
                            var limit = false
                            lateinit var demux: XmArchiveDemuxer
                            demux = XmArchiveDemuxer(true) { unit ->
                                if (unit is XmArchiveUnit.Video && !limit && !closed.get()) {
                                    val sample = assembler.assemble(unit)
                                    if (sample != null && !decoder.accept(sample)) { limit = true; demux.stop() }
                                }
                            }
                            val end = current.playArchive(username,password,entry,channel,from,until) { bytes ->
                                if (closed.get()) false else { demux.feed(bytes); !limit && !closed.get() }
                            }
                            if (!closed.get()) {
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
                        current.close()
                        if(client===current) client=null
                    }
                },"MyICSee-archive-video").start()
            }
            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) { close() }
        })
        dialog = AlertDialog.Builder(activity).setTitle(R.string.archive_play_title).setView(layout)
            .setNegativeButton(android.R.string.cancel,null).create().also { next ->
                next.setOnDismissListener { close() }
                next.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                next.show()
                next.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
    }
    private fun post(message:Int) {
        activity.runOnUiThread { if(!closed.get()&&!activity.isFinishing)status?.setText(message) }
    }
    override fun close() {
        if(!closed.compareAndSet(false,true))return
        client?.close(); client=null
        dialog?.setOnDismissListener(null);dialog?.dismiss();dialog=null;status=null
    }
}
