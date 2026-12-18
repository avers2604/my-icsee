package myicsee.app.camera

import android.media.Image
import android.media.MediaFormat
import android.os.Looper
import android.os.SystemClock
import myicsee.core.DetectionZones
import myicsee.core.LocalAnalysisSession
import myicsee.core.OnnxFloatTensor

/** Main-thread owner of optional foreground analysis. Runtime creation/disposal remains
 * with the independently approved runtime provider. No camera, codec or actuator is owned.
 */
internal class LocalPreviewAnalysisController(
    private val frame: CameraVideoFrame,
    private val modelWidth: Int,
    private val modelHeight: Int,
    capacity: Int,
    labels: Map<Int, String>,
    runModel: (ByteArray) -> Map<String, OnnxFloatTensor>?,
) : AutoCloseable {
    private val overlay = LocalPersonOverlay(frame.context)
    private val analysis = LocalAnalysisSession(modelWidth, modelHeight, capacity, labels,
        SystemClock::elapsedRealtime, runModel) { observation ->
        overlay.submit(observation.epoch, observation.capturedMs, observation.result)
    }
    private var lastEpoch = 0L
    private var activeEpoch: Long? = null
    private var closed = false

    /** Owner has established source orientation, foreground consent and valid zones. */
    fun start(epoch: Long, rotation: Int, mirror: Boolean, zones: DetectionZones): DecoderEndpoint? {
        mainThread()
        check(!closed)
        require(epoch > lastEpoch)
        require(rotation == 0 || rotation == 90 || rotation == 180 || rotation == 270)
        stop()
        lastEpoch = epoch
        analysis.start(epoch, zones)
        activeEpoch = epoch
        var attached = false
        try {
            attached = frame.attachAnalysisOverlay(overlay, epoch, rotation, mirror) { retire(epoch) }
            return if (attached) DecoderEndpoint(epoch, rotation) else null
        } finally {
            if (!attached) {
                retire(epoch)
                frame.clearAnalysisOverlay(overlay)
            }
        }
    }

    /** Epoch-bound endpoint can be retained by the decoder; stop invalidates old endpoints.
     * Input receipt is local monotonic time recorded before codec submission, not camera capture time.
     * Caller closes Image and releases output buffer immediately after output returns.
     */
    inner class DecoderEndpoint internal constructor(private val epoch: Long, private val rotation: Int) {
        fun input(ptsUs: Long, receivedMs: Long): Boolean = analysis.input(epoch, ptsUs, receivedMs)

        fun output(ptsUs: Long, image: Image?, format: MediaFormat?): Boolean =
            analysis.output(epoch, ptsUs) { worker, receipt ->
                DecoderYuvFrame.submitOrReject(worker, epoch, receipt, image, format,
                    rotation, modelWidth, modelHeight)
            }
    }

    private fun retire(epoch: Long) {
        mainThread()
        if (activeEpoch != epoch) return
        activeEpoch = null
        analysis.stop()
    }

    fun stop() {
        mainThread()
        activeEpoch?.let(::retire)
        frame.clearAnalysisOverlay(overlay)
    }

    override fun close() {
        mainThread()
        if (closed) return
        closed = true
        try {
            stop()
        } finally {
            analysis.close()
        }
    }

    /** Runtime owner calls after close, off the main/worker threads. */
    fun awaitTermination(timeoutMs: Long): Boolean {
        check(Looper.myLooper() != Looper.getMainLooper())
        return analysis.awaitTermination(timeoutMs)
    }

    private fun mainThread() = check(Looper.myLooper() == Looper.getMainLooper())
}
