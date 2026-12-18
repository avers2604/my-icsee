package myicsee.onnxreview

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import myicsee.app.camera.DecoderYuvFrame
import myicsee.core.DecoderTarget
import myicsee.core.DetectorSpec
import myicsee.core.FrameReceipt
import myicsee.core.FrameSize
import myicsee.core.LocalAnalysisSession
import myicsee.core.LocalObservationEnvelope
import myicsee.core.OnnxFloatTensor
import myicsee.core.PersonState
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Exact self-authored three-frame black AVC fixture, no real camera or network. */
internal object DecoderProbe {
    fun run(
        context: Context,
        labels: Map<Int, String>,
        runModel: (ByteArray) -> Map<String, OnnxFloatTensor>,
    ): String {
        // Local sample receipt time, independent of media PTS; not remote capture time.
        val results = ArrayBlockingQueue<LocalObservationEnvelope>(1)
        val analysis =
            LocalAnalysisSession(DetectorSpec(320, 320, 100, labels), SystemClock::elapsedRealtime, { rgb ->
                check(rgb.all { it == 0.toByte() })
                runModel(rgb)
            }, { results.offer(it) })
        val extractor = MediaExtractor()
        try {
            context.assets.openFd("decoder.mp4").use { asset ->
                check(asset.length == 1540L)
                extractor.setDataSource(asset.fileDescriptor, asset.startOffset, asset.length)
            }
            check(extractor.trackCount == 1)
            val format = extractor.getTrackFormat(0)
            check(format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_VIDEO_AVC)
            check(format.getInteger(MediaFormat.KEY_WIDTH) == 64 && format.getInteger(MediaFormat.KEY_HEIGHT) == 64)
            extractor.selectTrack(0)
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            var started = false
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                started = true
                analysis.start(1)
                var nextInputAt = SystemClock.elapsedRealtime()
                val times = mutableListOf<Long>()
                var inputEnded = false
                var outputEnded = false
                val info = MediaCodec.BufferInfo()
                val deadline = SystemClock.elapsedRealtime() + 60000L
                while (!outputEnded && SystemClock.elapsedRealtime() < deadline) {
                    if (!inputEnded && SystemClock.elapsedRealtime() >= nextInputAt) {
                        val index = codec.dequeueInputBuffer(10000L)
                        if (index >= 0) {
                            val buffer = checkNotNull(codec.getInputBuffer(index))
                            buffer.clear()
                            val size = extractor.readSampleData(buffer, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(index, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputEnded = true
                            } else {
                                check(size in 1..buffer.capacity() && extractor.sampleTime >= 0)
                                val receivedMs = SystemClock.elapsedRealtime()
                                val pts = extractor.sampleTime
                                check(analysis.input(1, pts, receivedMs))
                                codec.queueInputBuffer(index, 0, size, pts, 0)
                                extractor.advance()
                                // Pace the synthetic source so the inference admission policy is exercised
                                // with actual elapsed time, not a PTS-derived virtual clock.
                                nextInputAt = receivedMs + 500L
                            }
                        }
                    }
                    val index = codec.dequeueOutputBuffer(info, 10000L)
                    if (index < 0) continue
                    var receipt: Long? = null
                    var before = 0L
                    try {
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(times.size < 3 && info.presentationTimeUs == times.size * 500000L)
                            before = SystemClock.elapsedRealtimeNanos()
                            check(
                                analysis.output(1, info.presentationTimeUs) { worker, receivedMs ->
                                    checkNotNull(codec.getOutputImage(index)).use { image ->
                                        check(image.width == 64 && image.height == 64)
                                        receipt = receivedMs
                                        DecoderYuvFrame.submitOrReject(
                                            worker,
                                            FrameReceipt(1, receivedMs),
                                            image,
                                            codec.getOutputFormat(index),
                                            DecoderTarget(0, FrameSize(320, 320)),
                                        )
                                    }
                                },
                            )
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                    // Fixture only: wait after freeing codec storage. A live decoder must not wait here.
                    if (receipt != null) {
                        val envelope = checkNotNull(results.poll(2, TimeUnit.SECONDS))
                        check(envelope.epoch == 1L && envelope.capturedMs == receipt)
                        check(envelope.result.state == PersonState.ABSENT && envelope.result.box == null)
                        times.add((SystemClock.elapsedRealtimeNanos() - before) / 1000000L)
                        nextInputAt = maxOf(nextInputAt, SystemClock.elapsedRealtime() + 300L)
                    }
                }
                check(inputEnded && outputEnded && times.size == 3)
                // Independently exercise known-receipt missing image failure, not a fourth decoded frame.
                val missingAt = SystemClock.elapsedRealtime()
                check(analysis.input(1, 1500000L, missingAt))
                check(
                    !analysis.output(1, 1500000L) { worker, receivedMs ->
                        DecoderYuvFrame.submitOrReject(
                            worker,
                            FrameReceipt(1, receivedMs),
                            null,
                            null,
                            DecoderTarget(0, FrameSize(320, 320)),
                        )
                    },
                )
                val missing = checkNotNull(results.poll(2, TimeUnit.SECONDS))
                check(missing.epoch == 1L && missing.capturedMs == missingAt)
                check(missing.result.state == PersonState.UNAVAILABLE && missing.result.box == null)
                val sorted = times.sorted()
                return "3,3,${sorted[1]},${sorted[2]}"
            } finally {
                analysis.close()
                try {
                    if (started) codec.stop()
                } finally {
                    codec.release()
                }
            }
        } finally {
            try {
                extractor.release()
            } finally {
                // Isolated instrumentation is externally time-bounded by the host.
                // Do not unwind into OrtSession.close while a native run is still active.
                stopAndJoin(analysis)
            }
        }
    }

    private fun stopAndJoin(analysis: LocalAnalysisSession) {
        analysis.close()
        var interrupted = false
        try {
            while (true) {
                try {
                    if (analysis.awaitTermination(1000)) return
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }
}
