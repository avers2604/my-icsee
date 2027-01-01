package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.net.Network
import android.os.PowerManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import myicsee.app.R
import myicsee.core.PersonState
import java.util.concurrent.atomic.AtomicLong

private const val EDGE_DP = 20
private const val NORMAL_SAMPLE_MS = 250L
private const val ECO_SAMPLE_MS = 400L

internal class VisionTarget(
    val camera: CameraProfile,
    val lens: Int,
    val frame: CameraVideoFrame,
    val clock: AtomicLong,
    val network: Network,
    val replay: EncodedReplay? = null,
) {
    private val single = lens == 0 && !frame.region.split && !camera.hasSecondLens()

    fun supportsLight() = single

    // Keep automatic zone recalls single-source only. Pairing is exclusive to foreground follow.
    fun supportsPan() = single && camera.hasOnvif()

    val followPair = if (camera.hasSecondLens() && !frame.region.split && lens in 0..1) {
        val selected = if (lens == 0) camera else checkNotNull(camera.secondLens())
        val source = if (lens == 0) camera.firstSource else camera.secondSource
        PtzPairBinding(PtzCalibration(frame.context, camera.id), selected, source, lens)
            .takeIf { it.assigned() }
    } else null

    fun current(): Boolean =
        frame.isAttachedToWindow &&
            frame.isShown &&
            !frame.region.cropped &&
            CameraReachability.network(frame.context, camera) == network
}

internal class VisionOptions(
    val alerts: Boolean,
    val follow: Boolean,
    val zone: PtzZoneRequest? = null,
    val photo: Boolean = false,
    val economy: Boolean = false,
    val light: Boolean = false,
    val journal: VisionEventOptions? = null,
    val choosePerson: Boolean = false,
    val returnHome: Boolean = false,
    val autoOff: Boolean = false,
    val weatherFilter: Boolean = false,
    val lowLight: Boolean = false,
) {
    init {
        require(!follow || zone == null)
        require(!photo || alerts)
        require(follow || (!choosePerson && !returnHome))
        require(light || !autoOff)
    }

    fun sampleInterval(state: PersonState): Long =
        if (economy && !follow && zone == null && state == PersonState.ABSENT) ECO_SAMPLE_MS else NORMAL_SAMPLE_MS
}

/** Explicit, per-view opt-in. Creation is safe before Activity.onCreate. */
internal class PhoneVision(
    private val host: Activity,
    private val ended: () -> Unit = {},
) : AutoCloseable {
    private var dialog: AlertDialog? = null
    private var running: VisionSession? = null

    fun show(
        camera: CameraProfile,
        lens: Int,
        frame: CameraVideoFrame,
        clock: AtomicLong,
        network: Network?,
        replay: EncodedReplay? = null,
    ) {
        if (running != null) {
            close()
            ended()
            return
        }
        close()
        if (network == null || clock.get() < 0 || frame.region.cropped) {
            notice(R.string.vision_need_frame)
            ended()
            return
        }
        val target = VisionTarget(camera, lens, frame, clock, network, replay)
        val alerts = check(R.string.vision22_notify)
        val weather = check(R.string.conditions29_noise)
        val lowLight = check(R.string.conditions29_dark)
        val photo = check(R.string.vision22_crop)
        val economy = check(R.string.vision22_eco).apply {
            isChecked = host.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        }
        val light = check(R.string.vision26_light)
        val autoOff = check(R.string.light29_auto).apply { visible(false) }
        val lightHint = text(R.string.vision26_light_hint).apply { visible(false) }
        light.setOnCheckedChangeListener { _, on ->
            lightHint.visible(on)
            autoOff.visible(on)
            if (!on) autoOff.isChecked = false
        }
        val follow = check(R.string.vision_follow).apply {
            if (target.followPair != null) text = host.getString(R.string.ptz28_follow_dual, lens + 1)
        }
        val choosePerson = check(R.string.vision29_choose).apply { visible(false) }
        val returnHome = check(R.string.vision29_home).apply { visible(false) }
        val offer = check(R.string.ptz20_hint_enable)
        val once = check(R.string.ptz20_auto_enable)
        val other = CheckBox(host).apply {
            isSaveEnabled = false
            text = host.getString(R.string.ptz20_other_motor, 2 - lens, lens + 1)
        }
        once.visible(false)
        other.visible(false)
        follow.setOnCheckedChangeListener { _, on ->
            choosePerson.visible(on)
            returnHome.visible(on)
            if (!on) {
                choosePerson.isChecked = false
                returnHome.isChecked = false
            }
            offer.isEnabled = !on
            economy.isEnabled = !on
            if (on) economy.isChecked = false
        }
        offer.setOnCheckedChangeListener { _, on ->
            follow.isEnabled = !on
            economy.isEnabled = !on
            if (on) economy.isChecked = false
            if (!on) {
                once.isChecked = false
                other.isChecked = false
            }
            once.visible(on && target.supportsPan())
            other.visible(on && camera.hasSecondLens())
            dialog?.getButton(AlertDialog.BUTTON_POSITIVE)?.setText(
                if (on) R.string.ptz20_arm_start else R.string.vision_start,
            )
        }
        val events = VisionEventChoices(host, replay)
        val form =
            LinearLayout(host).apply {
                orientation = LinearLayout.VERTICAL
                val pad = LiveLayout.dp(host, EDGE_DP)
                setPadding(pad, 0, pad, 0)
                addView(text(R.string.vision_info))
                addNotificationChoice(this, alerts, photo)
                events.addTo(this)
                addView(weather)
                addView(lowLight)
                addView(text(R.string.conditions29_note))
                if (target.supportsLight()) {
                    addView(light)
                    addView(autoOff)
                    addView(lightHint)
                }
                addView(economy)
                addView(text(R.string.vision22_eco_hint))
                when {
                    target.supportsPan() || target.followPair != null -> {
                        addView(follow)
                        addView(choosePerson)
                        addView(returnHome)
                    }
                    camera.hasSecondLens() -> addView(text(R.string.ptz28_follow_hint))
                    else -> addView(text(R.string.vision_no_motor))
                }
                if (camera.hasOnvif() && !frame.region.split) {
                    addView(offer)
                    addView(once)
                    addView(other)
                }
            }
        dialog =
            AlertDialog
                .Builder(host)
                .setTitle(R.string.vision_phone)
                .setView(ScrollView(host).apply { addView(form) })
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.vision_start) { _, _ ->
                    dialog = null
                    val zone = if (offer.isChecked && !follow.isChecked) {
                        val motor = if (other.isChecked) 1 - lens else lens
                        PtzZoneRequest(motor, once.isChecked && target.supportsPan())
                    } else {
                        null
                    }
                    start(
                        target,
                        VisionOptions(
                            alerts.isChecked,
                            follow.isChecked,
                            zone,
                            photo = alerts.isChecked && photo.isChecked,
                            economy = economy.isChecked,
                            light = light.isChecked && target.supportsLight(),
                            journal = events.options(),
                            choosePerson = follow.isChecked && choosePerson.isChecked,
                            returnHome = follow.isChecked && returnHome.isChecked,
                            autoOff = target.supportsLight() && light.isChecked && autoOff.isChecked,
                            weatherFilter = weather.isChecked,
                            lowLight = lowLight.isChecked,
                        ),
                    )
                }.show()
        dialog?.setOnDismissListener { dismissed ->
            if (dialog === dismissed) {
                dialog = null
                ended()
            }
        }
    }

    private fun addNotificationChoice(
        form: LinearLayout,
        alerts: CheckBox,
        photo: CheckBox,
    ) {
        val notifications = CameraEventNotifications(host)
        if (notifications.allowed()) {
            val detail = text(R.string.vision22_detail)
            detail.visible(false)
            photo.visible(false)
            alerts.setOnCheckedChangeListener { _, on ->
                if (!on) photo.isChecked = false
                detail.visible(on)
                photo.visible(on)
            }
            form.addView(alerts)
            form.addView(detail)
            form.addView(photo)
        } else {
            form.addView(
                Button(host).apply {
                    setText(R.string.vision_grant)
                    isAllCaps = false
                    setOnClickListener {
                        close()
                        ended()
                        notifications.request(host)
                    }
                },
            )
        }
    }

    private fun text(id: Int) = TextView(host).apply { setText(id) }

    private fun check(id: Int) =
        CheckBox(host).apply {
            isSaveEnabled = false
            setText(id)
        }

    private fun start(
        target: VisionTarget,
        options: VisionOptions,
    ) {
        if (!target.current() || host.isFinishing || host.isInPictureInPictureMode) {
            notice(R.string.vision_need_frame)
            ended()
            return
        }
        val session =
            VisionSession(target, options) { previous ->
                if (running === previous) {
                    running = null
                    ended()
                }
            }
        running = session
        session.start()
    }

    private fun notice(id: Int) = Toast.makeText(host, id, Toast.LENGTH_SHORT).show()

    override fun close() {
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        dialog = null
        val current = running
        running = null
        current?.close()
    }
}
