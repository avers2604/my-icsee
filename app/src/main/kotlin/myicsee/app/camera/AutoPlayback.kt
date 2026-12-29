package myicsee.app.camera

import android.net.Network
import android.os.SystemClock
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import myicsee.app.R
import java.io.IOException

internal enum class RecoveryStep { STOP, RECONNECT, PROFILE, COMPATIBILITY }

private const val RECONNECT_MS = 1400L
private const val RECOVERY_MS = 900L

/** One bounded sequence per lens. A successful frame alone does not reset a flapping connection. */
internal class RecoveryBudget {
    private var reconnect = false
    private var fallback = false
    private var slow = false

    fun next(
        failure: Int,
        shown: Boolean,
        alternative: Boolean,
        compatible: Boolean,
    ): RecoveryStep {
        val lost = transportIssue(failure)
        // ENDED before first frame can mean either a bad URL or a camera that sent no RTP.
        // Permit a temporary trial only. Explicit timeouts always stay on the original stream.
        val video = formatIssue(failure) || failure == R.string.live_rtsp_no_frame
        val canBuffer = bufferingAllowed(compatible, failure)
        return when {
            lost && shown && !reconnect -> RecoveryStep.RECONNECT.also { reconnect = true }
            video && alternative && !fallback -> RecoveryStep.PROFILE.also { fallback = true }
            (video || lost) && canBuffer ->
                RecoveryStep.COMPATIBILITY.also { slow = true }
            else -> RecoveryStep.STOP
        }
    }

    private fun bufferingAllowed(
        compatible: Boolean,
        failure: Int,
    ) = !compatible && !slow && failure != R.string.live_rtsp_404

    companion object {
        // Buffering clears ready. A transport callback may even close the decoder before Android's onLost.
        fun resumable(
            rendered: Boolean,
            recovering: Boolean,
            failure: Int?,
        ) = if (failure == null) rendered else recovering && failure in transport

        fun transportIssue(failure: Int) = failure in transport

        fun formatIssue(failure: Int) = failure in format

        private val transport =
            setOf(
                R.string.live_rtsp_ended,
                R.string.live_rtsp_stalled,
                R.string.live_rtsp_socket,
                R.string.live_rtsp_timeout,
                R.string.live_rtsp_connect,
                R.string.live_rtsp_first_timeout,
                R.string.live_rtsp_long_timeout,
            )
        private val format =
            setOf(
                R.string.live_rtsp_no_video,
                R.string.live_decode_failed,
                R.string.live_stream_unsupported,
                R.string.live_rtsp_sdp,
                R.string.live_rtsp_hevc,
                R.string.live_rtsp_404,
            )
    }
}

internal fun alternateProfile(
    options: List<OnvifMediaCodec.Profile>,
    anchor: CameraProfile,
    current: CameraProfile,
    source: String,
): OnvifMediaCodec.Profile {
    val safe = availableProfiles(options, anchor.profileToken, source)
    return safe.firstOrNull { it.token != current.profileToken && it.encoding in setOf("H264", "H265") }
        ?: safe.first()
}

private class RecoverySlot {
    var budget = RecoveryBudget()
    var job: Job? = null
    var pending: CameraProfile? = null
    var seen = false

    @Volatile var client: OnvifMediaClient? = null

    fun cancel() {
        job?.cancel()
        job = null
        client?.close()
        client = null
    }
}

internal class AutoPlayback(
    private val host: CameraPreviewActivity,
    private val prefs: ViewerPrefs,
    private val save: (LiveCameraStream) -> Unit,
) {
    private val slots = mutableMapOf<Int, RecoverySlot>()

    fun cancel() {
        slots.values.forEach { it.cancel() }
        slots.clear()
    }

    fun cancel(index: Int) {
        slots.remove(index)?.cancel()
    }

    fun resumable(stream: LiveCameraStream): Boolean {
        val slot = slots[stream.index]
        val recovering = slot?.seen == true && slot.job?.isActive == true
        return RecoveryBudget.resumable(stream.rendered, recovering, stream.lastFailure)
    }

    fun failed(
        stream: LiveCameraStream,
        failure: Int,
        network: Network?,
    ) {
        if (network == null || !host.interactive) return
        if (!prefs.automatic) {
            if (stream.rendered && !LiveFailure.accessIssue(failure)) prefs.notifyLoss(stream.index)
            return
        }
        val anchor = anchor(stream) ?: return
        val slot = slots.getOrPut(stream.index) { RecoverySlot() }
        slot.cancel()
        val current = stream.quality ?: anchor
        if (current.user != anchor.user || current.password != anchor.password) return
        val xm = prefs.allowSecond && !current.hasOnvif() && StreamRepair.path(current) == "/1"
        slot.seen = slot.seen || stream.rendered
        val step = slot.budget.next(failure, slot.seen, anchor.hasOnvif() || xm, stream.compatible)
        if (step == RecoveryStep.STOP) {
            notifyInterruption(slot, stream.index, failure)
        } else {
            schedule(slot, stream, current, network, step)
        }
    }

    private fun notifyInterruption(
        slot: RecoverySlot,
        lens: Int,
        failure: Int,
    ) {
        if (slot.seen && !LiveFailure.accessIssue(failure)) prefs.notifyLoss(lens)
    }

    private fun anchor(stream: LiveCameraStream) = if (stream.index == 1) host.camera.secondLens() else host.camera

    private fun schedule(
        slot: RecoverySlot,
        stream: LiveCameraStream,
        current: CameraProfile,
        network: Network,
        step: RecoveryStep,
    ) {
        val owner = host.camera
        val cause = stream.lastFailure
        slot.job =
            host.lifecycleScope.launch {
                delay(if (step == RecoveryStep.RECONNECT) RECONNECT_MS else RECOVERY_MS)
                if (mayMigrate(stream, owner, network)) {
                    host.routeLost(network)
                    return@launch
                }
                if (!eligible(stream, owner, network)) return@launch
                host.message(
                    when (step) {
                        RecoveryStep.RECONNECT -> R.string.retry_same
                        RecoveryStep.PROFILE -> R.string.retry_profile
                        else -> R.string.retry_slow
                    },
                )
                val next =
                    if (step == RecoveryStep.PROFILE) {
                        replacement(slot, stream, current, network) ?: return@launch
                    } else {
                        current
                    }
                if (!eligible(stream, owner, network)) return@launch
                if (step == RecoveryStep.COMPATIBILITY) stream.compatible = true
                if (step == RecoveryStep.PROFILE) {
                    slot.pending = next.takeIf { cause != null && RecoveryBudget.formatIssue(cause) }
                }
                host.tryStream(stream, if (next === current) stream.quality else next, network)
            }
    }

    private fun mayMigrate(
        stream: LiveCameraStream,
        owner: CameraProfile,
        network: Network,
    ) = host.interactive &&
        owner === host.camera &&
        !stream.playing &&
        prefs.automatic &&
        resumable(stream) &&
        approvedAlternative(host, owner, network) != null

    private fun eligible(
        stream: LiveCameraStream,
        owner: CameraProfile,
        network: Network,
    ) = host.interactive &&
        owner === host.camera &&
        !stream.playing &&
        stream.lastFailure != null &&
        prefs.automatic &&
        network == CameraReachability.network(host, owner)

    private suspend fun replacement(
        slot: RecoverySlot,
        stream: LiveCameraStream,
        current: CameraProfile,
        network: Network,
    ): CameraProfile? {
        val base = anchor(stream) ?: return null
        if (!base.hasOnvif()) return StreamRepair.candidate(current, "/2", current.user, current.password)
        val source = if (stream.index == 1) host.camera.secondSource else host.camera.firstSource
        return try {
            withContext(Dispatchers.IO) {
                val result = OnvifDiscovery.Result(base.host(), base.deviceService)
                val client = OnvifMediaClient(host, result, base.user, base.password, network, cameraId = base.id)
                slot.client = client
                client.use {
                    if (slot.job?.isActive != true) return@use null
                    val choice = alternateProfile(it.profiles(), base, current, source)
                    if (slot.job?.isActive != true) return@use null
                    val url = it.stream(choice)
                    CameraProfile
                        .of(base.id, base.name, url, base.user, base.password)
                        ?.withOnvif(base.deviceService, choice.token)
                        ?.takeIf { profile -> profile.host() == base.host() && profile.port() == base.port() }
                }
            }
        } catch (_: CameraAccessDenied) {
            host.message(R.string.repair_denied)
            null
        } catch (_: IOException) {
            host.message(R.string.quality_failed)
            null
        } catch (_: SecurityException) {
            null
        } finally {
            slot.client = null
        }
    }

    fun ready(stream: LiveCameraStream) {
        val slot = slots[stream.index] ?: return
        slot.cancel()
        val current = stream.quality
        val clock = stream.videoClock
        val started = SystemClock.elapsedRealtime()
        slot.job =
            host.lifecycleScope.launch {
                delay(STABLE_MS)
                if (!stream.ready || !host.interactive || clock !== stream.videoClock) return@launch
                if (!steadyVideo(started, clock.get(), SystemClock.elapsedRealtime())) return@launch
                val unchanged = current != null && current === slot.pending && current === stream.quality
                if (unchanged && prefs.remember) {
                    save(stream)
                }
                slots.remove(stream.index)
            }
    }
}
