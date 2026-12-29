package myicsee.app.camera

import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.view.PixelCopy
import android.view.ViewTreeObserver
import android.widget.Toast
import myicsee.app.R
import myicsee.core.DetectionZones
import myicsee.core.LocalPersonGate
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import kotlin.math.max
import kotlin.math.roundToInt

private const val SAMPLE_MS = 250L
private const val POLL_MS = 80L
private const val CAPTURE_MAX_AGE = 300L
private const val MAX_IDLE_MS = 4000L
private const val EPOCH = 1L

/** Single outstanding PixelCopy. Never queues a frame while the previous inference is running. */
internal class VisionSession(
    private val target: VisionTarget,
    private val options: VisionOptions,
    private val finished: (VisionSession) -> Unit,
) : AutoCloseable {
    private val frame = target.frame
    private val overlay = LocalPersonOverlay(frame.context)
    private val app = frame.context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("MyICSee-local-vision")
    private val alerts = if (options.alerts) VisionAlerts(app) else null
    private val follower = if (options.follow) VisionFollower(target) else null
    private val worker = VisionRuntime(target, overlay, alerts, follower)
    private val tick = Runnable { sample() }
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (!it) close() }
    private val stop = VisionStop(frame)
    private var lastFrame = -1L
    private var lastCopy = 0L
    private var copiedAt = 0L
    private var observing: ViewTreeObserver? = null
    private lateinit var background: Handler

    @Volatile private var closed = false

    fun start() {
        val surface = frame.surface
        if (surface.width == 0 || surface.height == 0 || !surface.holder.surface.isValid) {
            fail(R.string.vision_need_frame)
            return
        }
        val scale = PERSON_EDGE.toFloat() / max(surface.width, surface.height)
        val shape =
            VisionInput(
                (surface.width * scale).roundToInt().coerceAtLeast(1),
                (surface.height * scale).roundToInt().coerceAtLeast(1),
            )
        if (!frame.attachAnalysisOverlay(overlay, EPOCH, 0, false) { close() }) {
            fail(R.string.vision_need_frame)
            return
        }
        stop.show(::close)
        thread.start()
        background = Handler(thread.looper)
        background.post {
            val result = runCatching { worker.open(shape) }.getOrDefault(R.string.vision_error)
            main.post { ready(result) }
        }
    }

    private fun ready(result: Int) {
        if (closed) return
        if (result != 0) {
            fail(result)
            return
        }
        observing = frame.viewTreeObserver.also { it.addOnWindowFocusChangeListener(focus) }
        stop.describe(if (options.follow) R.string.vision_patrol_stop else R.string.vision_stop)
        lastCopy = SystemClock.elapsedRealtime()
        main.post(tick)
    }

    private fun sample() {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        val captured = target.clock.get()
        when {
            !frame.hasWindowFocus() || !target.current() -> close()
            now - lastCopy > MAX_IDLE_MS -> fail(R.string.vision_stalled)
            captured <= lastFrame || now - captured !in 0L..CAPTURE_MAX_AGE -> main.postDelayed(tick, POLL_MS)
            else -> {
                copiedAt = now
                lastFrame = captured
                copy(captured)
            }
        }
    }

    private fun copy(captured: Long) {
        try {
            PixelCopy.request(frame.surface, worker.input, { status ->
                if (!closed && status == PixelCopy.SUCCESS) {
                    val result = runCatching { worker.analyze(captured) }.getOrDefault(R.string.vision_error)
                    main.post { completed(result) }
                } else if (!closed) {
                    main.postDelayed(tick, POLL_MS)
                }
            }, background)
        } catch (_: IllegalArgumentException) {
            fail(R.string.vision_need_frame)
        }
    }

    private fun completed(result: Int) {
        if (closed) return
        if (result != 0) {
            fail(result)
            return
        }
        lastCopy = SystemClock.elapsedRealtime()
        val delay = (SAMPLE_MS - (lastCopy - copiedAt)).coerceAtLeast(POLL_MS)
        main.postDelayed(tick, delay)
    }

    private fun fail(message: Int) {
        if (!closed) Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        close()
    }

    override fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(tick)
        observing?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focus)
        follower?.close()
        alerts?.close()
        frame.clearAnalysisOverlay(overlay)
        stop.close()
        if (::background.isInitialized) {
            background.post {
                try {
                    worker.close()
                } finally {
                    thread.quitSafely()
                }
            }
        }
        finished(this)
    }
}

/** Only the dedicated worker accesses model tensors and the confirmation policy. */
private class VisionRuntime(
    private val target: VisionTarget,
    private val overlay: LocalPersonOverlay,
    private val alerts: VisionAlerts?,
    private val follower: VisionFollower?,
) : AutoCloseable {
    private val gate = LocalPersonGate()
    private lateinit var zones: DetectionZones
    private lateinit var model: PhoneDetector
    lateinit var input: Bitmap
        private set

    fun open(shape: VisionInput): Int {
        val app = target.frame.context.applicationContext
        zones =
            when (val state = CameraZoneStore.load(app, target.camera.id, target.lens)) {
                CameraZoneRead.Failed -> return R.string.zone_read_failed
                CameraZoneRead.Missing -> DetectionZones()
                is CameraZoneRead.Ready -> state.zones
            }
        gate.start(EPOCH)
        input = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
        model = PhoneDetector.open(app, shape)
        return runCatching { follower?.prepare() }.fold({ 0 }, { R.string.vision_motion_unavailable })
    }

    fun analyze(captured: Long): Int {
        val people = model.detect(input)
        val valid = checkNotNull(zones.filter(people))
        val observation = gate.observe(EPOCH, captured, SystemClock.elapsedRealtime(), valid)
        val delivered = overlay.submit(EPOCH, captured, observation)
        if (!delivered) return 0
        observation.box?.let { alerts?.show(input, it) }
        val motor = follower
        return if (motor == null) {
            0
        } else {
            val unique = if (people.size == 1) observation else PersonObservation(PersonState.AMBIGUOUS)
            runCatching { motor.accept(unique, captured) }
                .fold({ if (it) 0 else R.string.vision_motion_ended }, { R.string.vision_motion_failed })
        }
    }

    override fun close() {
        gate.stop()
        if (::model.isInitialized) model.close()
    }
}
