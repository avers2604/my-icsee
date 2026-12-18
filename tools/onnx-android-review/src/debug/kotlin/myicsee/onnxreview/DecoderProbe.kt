package myicsee.onnxreview

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import myicsee.app.camera.DecoderYuvFrame
import myicsee.core.DecoderFrameLedger
import myicsee.core.LocalYuvInference
import myicsee.core.OnnxFloatTensor
import myicsee.core.PersonState

/** Exact self-authored three-frame black AVC fixture, no real camera or network. */
internal object DecoderProbe {
    fun run(context: Context, labels: Map<Int, String>,
            runModel: (ByteArray) -> Map<String, OnnxFloatTensor>): String {
        // Local sample receipt time, independent of media PTS; not remote capture time.
        val ledger = DecoderFrameLedger()
        val inference = LocalYuvInference(320, 320, 100, labels, SystemClock::elapsedRealtime) { rgb ->
            check(rgb.all { it == 0.toByte() })
            runModel(rgb)
        }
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
                inference.start(1)
                ledger.start(1)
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
                                check(ledger.record(1, pts, receivedMs, receivedMs))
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
                    try {
                        outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                            check(times.size < 3 && info.presentationTimeUs == times.size * 500000L)
                            val receivedMs = checkNotNull(ledger.consume(1, info.presentationTimeUs,
                                SystemClock.elapsedRealtime()))
                            checkNotNull(codec.getOutputImage(index)).use { image ->
                                check(image.width == 64 && image.height == 64)
                                val before = SystemClock.elapsedRealtimeNanos()
                                val frame = checkNotNull(DecoderYuvFrame.borrow(
                                    image, codec.getOutputFormat(index), 0, 320, 320))
                                val observation = frame.process(inference, 1, receivedMs)
                                check(observation?.state == PersonState.ABSENT && observation.box == null)
                                times.add((SystemClock.elapsedRealtimeNanos() - before) / 1000000L)
                                // Allow the next sample only after the actual inference interval.
                                nextInputAt = maxOf(nextInputAt, SystemClock.elapsedRealtime() + 300L)
                            }
                        }
                    } finally {
                        codec.releaseOutputBuffer(index, false)
                    }
                }
                check(inputEnded && outputEnded && times.size == 3)
                val sorted = times.sorted()
                return "3,3,${sorted[1]},${sorted[2]}"
            } finally {
                ledger.stop()
                inference.stop()
                try {
                    if (started) codec.stop()
                } finally {
                    codec.release()
                }
            }
        } finally {
            extractor.release()
        }
    }
}
