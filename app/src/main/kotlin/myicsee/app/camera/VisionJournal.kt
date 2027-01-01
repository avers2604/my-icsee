package myicsee.app.camera

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import myicsee.app.R
import myicsee.core.AlarmEvent
import myicsee.core.DetectionZones
import myicsee.core.PersonObservation
import myicsee.core.PhoneOrigin
import myicsee.core.PhoneSignal
import java.util.concurrent.atomic.AtomicBoolean

/** Session-scoped opt-in. The stream index is never guessed to be a DVR-IP channel.
 * All I/O runs away from the inference, PTZ and UI threads. No uncropped bitmap is retained. */
internal class VisionJournal(target: VisionTarget, options: VisionEventOptions) : AutoCloseable {
    private val app = target.frame.context.applicationContext
    private val id = target.camera.id
    private val lens = target.lens
    private val policy = VisionEventPolicy(options)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())
    private val warned = AtomicBoolean()
    private val pending = ArrayList<PhoneSignal>(5)
    private val replay = target.replay?.takeIf { options.clips && it.seconds == 0 }
    @Volatile private var ownsReplay = false
    private var clipAt = -1L
    private var marker: ReplayUnit? = null
    private var nextClip = 0L
    private var remaining = 5
    private val exporting = AtomicBoolean()
    @Volatile private var closed = false
    val objects = if (options.animals || options.vehicles || options.unattended) ArrayList<VisionObject>() else null

    fun start() {
        if (replay != null && replay.seconds == 0) {
            replay.enable(10, false)
            ownsReplay = true
        }
    }

    private fun message(text: Int) {
        main.post {
            if (!closed) Toast.makeText(app, text, Toast.LENGTH_SHORT).show()
        }
    }

    fun observe(person: PersonObservation, zones: DetectionZones, captured: Long, unoccupied: Boolean) {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        pending.clear()
        policy.observe(person, objects.orEmpty(), zones, captured, now, unoccupied) { pending.add(it) }
        if (pending.isNotEmpty()) {
            val at = System.currentTimeMillis() - (now - captured)
            val batch = pending.map { AlarmEvent(null, it.kind, true, at, phone = PhoneOrigin(it, lens)) }
            scope.launch {
                for (event in batch) {
                    if (closed) return@launch
                    if (CameraEventStore.append(app, id, event) == null && warned.compareAndSet(false, true)) {
                        message(R.string.feed21_save_failed)
                    }
                }
            }
            if (ownsReplay && clipAt < 0 && now >= nextClip && remaining > 0 && !exporting.get()) {
                marker = replay?.marker()
                clipAt = now
            }
        }
        // Keep a little action after arrival. A decoder reset or missing keyframe can
        // discard earlier frames. Never publish a clip made wholly after the trigger.
        if (clipAt >= 0 && now - clipAt >= 2_000L) export(now)
    }

    private fun export(now: Long) {
        val elapsed = now - clipAt
        clipAt = -1L
        nextClip = now + 30_000L
        val clip = marker?.takeIf { elapsed <= 4_000L }?.let { replay?.eventClip(it) }
        marker = null
        if (clip == null) {
            message(R.string.vision28_buffer)
            return
        }
        remaining--
        exporting.set(true)
        scope.launch {
            try {
                if (closed) return@launch
                val result = runCatching { LiveCaptureStore(app).replay(clip) }
                message(if (result.isSuccess) R.string.replay_saved else R.string.capture_video_failed)
            } finally {
                exporting.set(false)
            }
        }
    }

    override fun close() {
        closed = true
        scope.cancel()
        if (ownsReplay) replay?.enable(0, false)
        ownsReplay = false
    }
}
