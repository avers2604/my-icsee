package myicsee.app.camera

import android.app.Activity
import android.app.AlertDialog
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.core.DetectionZones
import myicsee.core.NormalizedBox
import myicsee.core.ZoneKind
import kotlin.math.roundToInt

/** A binding cannot target a motor or reconstruct a command. Resolve it from the live preset list. */
internal class PtzZoneLink(
    private val motorKey: String,
    val lens: Int,
    val index: Int,
    val box: NormalizedBox,
) {
    val key = "zone:$motorKey:$lens:$index"

    fun mark(preset: Preset) =
        PtzCalibration.tag(
            key,
            box.left.toBits().toString(),
            box.top.toBits().toString(),
            box.right.toBits().toString(),
            box.bottom.toBits().toString(),
            preset.token,
            preset.name,
        )

    fun resolve(mark: String?, current: List<Preset>): Preset? =
        if (mark == null) null else current.singleOrNull { this.mark(it) == mark }

    companion object {
        fun available(key: String, lens: Int, zones: DetectionZones) =
            zones.boxes(ZoneKind.INCLUDE).mapIndexed { index, box -> PtzZoneLink(key, lens, index, box) }
    }
}

/** Manual shortcuts only. Never subscribe to detections or switch the active motor. */
internal class PtzZoneMap(
    private val host: Activity,
    private val id: String,
    private val paired: Boolean,
    private val motorKey: String,
    private val presets: List<Preset>,
    private val go: (Preset) -> Unit,
) : AutoCloseable {
    private val calibration = PtzCalibration(host, id)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val body = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        val inset = LiveLayout.dp(host, 16)
        setPadding(inset, inset, inset, inset)
    }
    private var dialog: AlertDialog? = null
    private var choice: AlertDialog? = null
    private var closed = false

    fun show() {
        if (closed || host.isFinishing || dialog != null) return
        val hint = TextView(host).apply { setText(R.string.zone_loading) }
        body.addView(hint)
        dialog = AlertDialog.Builder(host)
            .setTitle(R.string.ptz20_zones)
            .setView(ScrollView(host).apply { addView(body) })
            .setNegativeButton(android.R.string.cancel, null)
            .setOnDismissListener { close() }
            .show()
        scope.launch {
            val rows = withContext(Dispatchers.IO) {
                val lenses = if (paired) 0..1 else 0..0
                lenses.map { CameraZoneStore.load(host.applicationContext, id, it) }
            }
            if (closed || host.isFinishing) return@launch
            if (CameraZoneRead.Failed in rows) {
                hint.setText(R.string.zone_read_failed)
                return@launch
            }
            val links = rows.flatMapIndexed { index, row ->
                if (row is CameraZoneRead.Ready) PtzZoneLink.available(motorKey, index, row.zones) else emptyList()
            }
            hint.setText(if (links.isEmpty()) R.string.ptz20_zone_empty else R.string.ptz20_zone_help)
            links.forEach { link ->
                val row = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
                body.addView(row)
                describe(row, link)
            }
        }
    }

    private fun describe(row: LinearLayout, link: PtzZoneLink) {
        row.removeAllViews()
        val saved = link.resolve(calibration.read(link.key), presets)
        val title = with(link.box) {
            host.getString(
                R.string.ptz20_zone_label, link.lens + 1, link.index + 1,
                left.percent(), right.percent(), top.percent(), bottom.percent(),
            )
        }
        row.addView(TextView(host).apply {
            val pad = LiveLayout.dp(host, 12)
            setPadding(0, pad, 0, pad)
            text = title
        })

        fun button(label: Int, action: () -> Unit) {
            row.addView(Button(host).apply {
                PlayerControls.tile(this, 0, label)
                setOnClickListener { if (!closed && choice?.isShowing != true) action() }
            })
        }

        if (saved != null) {
            row.addView(TextView(host).apply { text = host.getString(R.string.ptz20_zone_current, saved.name) })
            button(R.string.ptz20_zone_go) { confirm(link, saved) }
        }
        button(if (saved == null) R.string.ptz20_zone_pick else R.string.ptz20_zone_change) {
            choice = AlertDialog.Builder(host)
                .setTitle(title)
                .setItems(presets.map { it.name }.toTypedArray()) { _, index ->
                    if (!closed) {
                        calibration.remember(link.key, link.mark(presets[index]))
                        describe(row, link)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        if (saved != null) {
            button(R.string.ptz20_zone_remove) {
                calibration.remember(link.key, null)
                describe(row, link)
            }
        }
    }

    private fun confirm(link: PtzZoneLink, preset: Preset) {
        choice = AlertDialog.Builder(host)
            .setMessage(host.getString(R.string.ptz20_zone_confirm, preset.name))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.ptz20_zone_go) { _, _ ->
                if (!closed && !host.isFinishing && link.resolve(calibration.read(link.key), presets) === preset) {
                    close()
                    go(preset)
                }
            }
            .show()
    }

    override fun close() {
        if (closed) return
        closed = true
        scope.cancel()
        choice?.dismiss()
        dialog?.dismiss()
    }

    private fun Float.percent() = (this * 100f).roundToInt()
}
