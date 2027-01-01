package myicsee.app.camera

import android.app.AlertDialog
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.PixelCopy
import android.view.ViewTreeObserver
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import myicsee.app.R
import myicsee.core.DetectionZones
import myicsee.core.LocalPersonGate
import myicsee.core.PersonObservation
import myicsee.core.PersonState
import kotlin.math.max
import kotlin.math.roundToInt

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
    private val alerts = if (options.alerts) VisionAlerts(app, options.photo) else null
    private val follower = if (options.follow) VisionFollower(target) else null
    private val zone = options.zone?.let { PtzZoneSession(target, it) }
    private val power = app.getSystemService(PowerManager::class.java)
    private val journal = options.journal?.let { VisionJournal(target, it) }
    private val choice = if (options.choosePerson) VisionChoice() else null
    private val targets = choice?.let { VisionChoiceButtons(frame, it) }
    private val worker = VisionRuntime(target, overlay, alerts, follower, zone, options, journal, choice)
    private var homeDialog: AlertDialog? = null
    private val tick = Runnable { sample() }
    private val lifecycle = (frame.context as? LifecycleOwner)?.lifecycle
    private val pause = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_DESTROY) close()
    }
    private val focus = ViewTreeObserver.OnWindowFocusChangeListener { if (!it) close() }
    private val stop = VisionStop(frame)
    private var lastFrame = -1L
    private var lastCopy = 0L
    private var copiedAt = 0L
    private var observing: ViewTreeObserver? = null
    private lateinit var background: Handler

    @Volatile private var closed = false

    fun start() {
        if (overheated()) {
            fail(R.string.vision26_hot)
            return
        }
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
        lifecycle?.addObserver(pause)
        if (closed) return
        stop.show(::close)
        thread.start()
        background = Handler(thread.looper)
        background.post {
            if (closed) return@post
            val result = runCatching { worker.open(shape) }.getOrDefault(R.string.vision_error)
            if (!closed) main.post { ready(result) }
        }
    }

    private fun ready(result: Int) {
        if (closed) return
        if (result != 0) {
            fail(result)
            return
        }
        if (options.returnHome) {
            val motor = checkNotNull(follower)
            val presets = motor.positions()
            if (!frame.hasWindowFocus() || !target.current() || presets.isEmpty()) {
                fail(R.string.vision29_no_home)
                return
            }
            var selected = -1
            val names = presets.mapIndexed { index, preset -> "${index + 1} · ${preset.name}" }.toTypedArray()
            val dialog = AlertDialog.Builder(frame.context)
                .setTitle(R.string.vision29_select)
                .setSingleChoiceItems(names, -1) { d, index ->
                    selected = index
                    (d as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                }
                .setPositiveButton(R.string.vision_start) { _, _ ->
                    if (!closed && selected in presets.indices) motor.arm(presets[selected])
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            homeDialog = dialog
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
            dialog.setOnDismissListener {
                homeDialog = null
                if (motor.armed) waitForFocus(SystemClock.elapsedRealtime()) else close()
            }
            return
        }
        waitForFocus(SystemClock.elapsedRealtime())
    }

    private fun waitForFocus(started: Long) {
        if (closed) return
        when {
            !target.current() || SystemClock.elapsedRealtime() - started > 750 -> close()
            !frame.hasWindowFocus() -> main.postDelayed({ waitForFocus(started) }, 40L)
            else -> begin()
        }
    }

    private fun begin() {
        if (closed || !frame.hasWindowFocus() || !target.current()) {
            close()
            return
        }
        if (choice != null) Toast.makeText(app, R.string.vision29_tap, Toast.LENGTH_LONG).show()
        journal?.start()
        observing = frame.viewTreeObserver.also { it.addOnWindowFocusChangeListener(focus) }
        val zoneRequest = options.zone
        if (zoneRequest != null) {
            stop.describe(R.string.ptz20_zone_stop)
            val notice = if (zoneRequest.automatic) R.string.ptz20_auto_wait else R.string.ptz20_hint_wait
            Toast.makeText(app, notice, Toast.LENGTH_LONG).show()
        } else {
            stop.describe(if (options.follow) R.string.vision_patrol_stop else R.string.vision_stop)
        }
        lastCopy = SystemClock.elapsedRealtime()
        main.post(tick)
    }

    private fun overheated() =
        (power?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >= PowerManager.THERMAL_STATUS_SEVERE

    private fun sample() {
        if (closed) return
        val now = SystemClock.elapsedRealtime()
        val captured = target.clock.get()
        when {
            !frame.hasWindowFocus() || !target.current() -> close()
            overheated() -> fail(R.string.vision26_hot)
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
        zone?.showHint()
        targets?.update()
        val delay = (worker.sampleInterval - (lastCopy - copiedAt)).coerceAtLeast(POLL_MS)
        main.postDelayed(tick, delay)
    }

    private fun fail(message: Int) {
        if (!closed) Toast.makeText(app, message, Toast.LENGTH_LONG).show()
        close()
    }

    override fun close() {
        if (closed) return
        closed = true
        homeDialog?.setOnDismissListener(null)
        homeDialog?.dismiss()
        homeDialog = null
        targets?.close()
        worker.stopLight()
        zone?.close()
        follower?.close()
        lifecycle?.removeObserver(pause)
        main.removeCallbacks(tick)
        observing?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(focus)
        alerts?.close()
        journal?.close()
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
    private val zone: PtzZoneSession?,
    private val options: VisionOptions,
    private val journal: VisionJournal?,
    private val choice: VisionChoice?,
) : AutoCloseable {
    @Volatile var sampleInterval = options.sampleInterval(PersonState.UNAVAILABLE)
        private set

    private val light = if (options.light && target.supportsLight()) VisionLight(target, options.autoOff) else null
    private val conditions = if (options.weatherFilter || options.lowLight) {
        VisionConditions(options.weatherFilter, options.lowLight)
    } else null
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
        zone?.let { route ->
            return runCatching { route.prepare(zones) }.getOrDefault(R.string.camera_ptz_failed)
        }
        return runCatching { follower?.prepare() }.fold({ 0 }, { R.string.vision_motion_unavailable })
    }

    fun analyze(captured: Long): Int {
        val people = model.detect(input, journal?.objects)
        val valid = if (people.isEmpty()) people else checkNotNull(zones.filter(people))
        val observation = gate.observe(EPOCH, captured, SystemClock.elapsedRealtime(), valid)
        // An uncertain candidate in a watched zone is not a clear frame. Keep the
        // normal sampling rate and break any pending alert rearm without affecting PTZ.
        val presence = if (valid.isNotEmpty() && observation.state == PersonState.ABSENT) {
            PersonObservation(PersonState.CONFIRMING)
        } else {
            observation
        }
        // Scene adjustments are confined to the overlay and alerts. PTZ and lighting
        // consume the unchanged confidence gate and the full set of raw detections.
        val display = conditions?.observe(
            presence, valid, if (options.lowLight) model.lightLevel() else 255, captured, SystemClock.elapsedRealtime(),
        ) ?: presence
        sampleInterval = options.sampleInterval(presence.state)
        val chosen = choice?.observe(people, valid, captured, SystemClock.elapsedRealtime())
        val delivered = overlay.submit(EPOCH, captured, chosen ?: display)
        if (!delivered) return 0
        alerts?.observe(input, display, captured)
        journal?.observe(display, zones, captured, people.isEmpty())
        if (light == null && zone == null && follower == null) return 0
        val unique = if (people.size == 1) observation else PersonObservation(PersonState.AMBIGUOUS)
        val emptyScene = people.isEmpty() && observation.state == PersonState.ABSENT
        light?.observe(when {
            people.isEmpty() -> observation
            people.size == 1 && observation.state == PersonState.PRESENT -> observation
            else -> PersonObservation(PersonState.AMBIGUOUS)
        }, captured)
        zone?.let { route ->
            val zoneState = if (people.isEmpty()) observation else unique
            return runCatching { route.observe(zoneState, captured) }.getOrDefault(R.string.camera_ptz_uncertain)
        }
        val motor = follower
        return if (motor == null) {
            0
        } else {
            runCatching {
                if (motor.returnIfClear(emptyScene, captured)) R.string.vision29_recalled
                else if (motor.accept(chosen ?: unique, captured)) 0
                else R.string.vision_motion_ended
            }.getOrDefault(R.string.vision_motion_failed)
        }
    }

    fun stopLight() {
        light?.close()
    }

    override fun close() {
        gate.stop()
        if (::model.isInitialized) model.close()
    }
}
