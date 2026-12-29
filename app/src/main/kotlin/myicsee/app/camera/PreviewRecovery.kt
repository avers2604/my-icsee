package myicsee.app.camera

import android.net.Network
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R

/** The viewer owns playback. This controller handles explicit choices and verified persistence. */
internal class PreviewRecovery(
    private val host: CameraPreviewActivity,
    private val route: PreviewRoute,
) {
    private var saving = false

    fun bind(
        ui: LivePreviewUi,
        active: () -> LiveCameraStream,
        failed: () -> LiveCameraStream?,
    ) {
        ui.quality.setOnClickListener { chooseQuality(active()) }
        ui.repair.setOnClickListener { failed()?.let(::repair) }
        ui.rememberStream.setOnClickListener { rememberStream(active()) }
        ui.restoreStream.setOnClickListener {
            if (host.interactive && !saving && !host.recording) {
                val stream = active()
                host.cancelRecovery(stream)
                applyRepair(stream, RepairOption.RESET)
            }
        }
    }

    fun update(
        ui: LivePreviewUi,
        active: LiveCameraStream,
        failed: LiveCameraStream?,
        talking: Boolean,
    ) {
        ui.repair.visible(failed != null)
        ui.repair.isEnabled = !talking && !saving
        val trial = active.quality
        val canSave = trial != null && active.rendered && RecoveredProfile.changed(host.camera, trial, active.index)
        ui.restoreStream.visible(canSave)
        ui.restoreStream.isEnabled = !saving && !talking && !host.recording
        ui.rememberStream.visible(canSave)
        ui.rememberStream.isEnabled = !saving && !talking
    }

    private fun repair(stream: LiveCameraStream) {
        host.cancelRecovery(stream)
        val owner = host.camera
        host.present(mute = true) {
            StreamRepairDialog(host, owner, stream) { action ->
                if (host.interactive && !stream.playing && host.camera === owner) applyRepair(stream, action)
            }.also { it.show() }
        }
    }

    private fun network(): Network? {
        val net = route.network ?: CameraReachability.network(host, host.camera)
        if (net == null) host.message(host.networkError())
        return net
    }

    private fun applyRepair(
        stream: LiveCameraStream,
        action: RepairOption,
    ) {
        val owner = host.camera
        val current = if (owner.hasOnvif()) owner else stream.quality ?: owner
        val expected = network() ?: return
        when (action) {
            RepairOption.PROFILES -> chooseQuality(stream)
            RepairOption.EDIT ->
                host.present {
                    StreamEditor(host, current) { next ->
                        if (host.interactive && owner === host.camera) host.tryStream(stream, next, expected)
                    }.also { it.show() }
                }
            RepairOption.COMPATIBILITY -> {
                stream.compatible = !stream.compatible
                host.tryStream(stream, stream.quality, expected)
            }
            RepairOption.RESET -> {
                stream.compatible = false
                host.tryStream(stream, null, expected)
            }
        }
    }

    private fun chooseQuality(stream: LiveCameraStream) {
        val owner = host.camera
        val anchor = (if (stream.index == 1) owner.secondLens() else owner) ?: return
        val current = stream.quality ?: anchor
        val source = if (stream.index == 1) owner.secondSource else owner.firstSource
        val expected = network() ?: return
        if (anchor.hasOnvif()) {
            host.present(mute = true) {
                CameraQualityDialog(host, anchor, current, source, expected) { result ->
                    if (host.interactive && host.camera === owner) host.tryStream(stream, result, expected)
                }.also { it.show() }
            }
        }
    }

    fun rememberStream(stream: LiveCameraStream) {
        if (!host.interactive || saving || !stream.rendered) return
        val owner = host.camera
        val trial = stream.quality ?: return
        if (route.network == null || !RecoveredProfile.changed(owner, trial, stream.index)) return
        saving = true
        host.refresh()
        host.lifecycleScope.launch {
            val result =
                withContext(Dispatchers.IO) {
                    StreamRepair.save(host.applicationContext, owner, trial, stream.index)
                }
            saving = false
            if (result != null) {
                if (owner === host.camera && trial === stream.quality) stream.quality = null
                host.savedStream(owner, result)
            }
            val status = if (result != null) R.string.repair_saved else R.string.repair_save_failed
            if (host.interactive) host.message(status)
            host.refresh()
        }
    }
}
