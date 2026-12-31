package myicsee.app.camera

import android.media.MediaCodec
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplayAdapterAndroidTest {
    private val video = Format.Builder().setSampleMimeType("video/avc").setWidth(640).setHeight(480).build()
    private val aac = Format.Builder().setSampleMimeType("audio/mp4a-latm")
        .setInitializationData(listOf(byteArrayOf(0x12,0x10))).setSampleRate(44100).setChannelCount(2).build()
    private val key = byteArrayOf(0,0,1,101,17)
    private val delta = byteArrayOf(0,0,1,65,21)
    private val replay = EncodedReplay()
    private val input = ByteBuffer.allocateDirect(64)
    private var sent = 0

    private fun adapter(buffers: Map<Int, ByteBuffer> = emptyMap()): ReplayAdapter {
        val codec = Proxy.newProxyInstance(MediaCodecAdapter::class.java.classLoader,
            arrayOf(MediaCodecAdapter::class.java)) { _, method, args ->
            when (method.name) {
                "getInputBuffer" -> buffers[args[0] as Int] ?: input
                "queueInputBuffer" -> { sent++; null }
                "release", "flush" -> null
                else -> error(method.name)
            }
        } as MediaCodecAdapter
        return ReplayAdapter(codec, video, replay)
    }

    @Test fun independentDecoderSlotsSurviveReplayActivationAndReuse() {
        val codec = adapter(mapOf(400 to ByteBuffer.wrap(key), 3 to ByteBuffer.wrap(delta)))
        codec.getInputBuffer(3)
        codec.getInputBuffer(400)
        replay.enable(10, false)
        codec.queueInputBuffer(400, 0, key.size, 0, 0)
        codec.queueInputBuffer(3, 0, delta.size, 1_000_000, 0)
        assertEquals(1, replay.duration())
        codec.getInputBuffer(3)
        codec.queueInputBuffer(3, 0, delta.size, 2_000_000, 0)
        assertEquals(2, replay.duration())
        assertEquals(3, sent)
        codec.release()
    }

    @Test fun passesDecoderInputWithoutPositionChangesAndFlushesWhenInputIsLost() {
        replay.enable(10, false)
        val codec = adapter()
        fun queue(data: ByteArray, time: Long, flags: Int = 0) {
            val b = requireNotNull(codec.getInputBuffer(3))
            b.clear()
            b.position(4)
            b.put(data)
            b.limit(b.position())
            b.position(2)
            codec.queueInputBuffer(3, 4, data.size, time, flags)
            assertEquals(2, b.position())
            assertEquals(data.size + 4, b.limit())
        }
        queue(key, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG)
        queue(delta, 500_000)
        assertNull(replay.snapshot())
        queue(key, 1_000_000)
        queue(delta, 2_000_000)
        assertEquals(1, replay.duration())
        assertNotNull(replay.snapshot())
        codec.queueInputBuffer(4,0,5,3_000_000,0)
        assertNull(replay.snapshot())
        queue(delta, 4_000_000)
        assertNull(replay.snapshot())
        assertEquals(6, sent)
        queue(key, 5_000_000)
        queue(delta, 6_000_000)
        codec.flush()
        assertNull(replay.snapshot())
        codec.release()
    }

    @Test fun soundRequiresAnExplicitOptInAndDisablingClearsMemory() {
        fun push() {
            replay.accept(video,key,0,false)
            replay.accept(aac,byteArrayOf(4),100_000,true)
            replay.accept(video,delta,2_000_000,false)
        }
        push()
        assertNull(replay.snapshot())
        replay.enable(10,false)
        push()
        assertFalse(requireNotNull(replay.snapshot()).hasAudio)
        replay.enable(30,true)
        push()
        assertTrue(requireNotNull(replay.snapshot()).hasAudio)
        assertFalse(requireNotNull(replay.snapshot(includeAudio = false)).hasAudio)
        replay.enable(0,false)
        assertNull(replay.snapshot())
        assertEquals(0,replay.duration())
    }

    @Test fun changingAacDoesNotInvalidateIntactVideo() {
        replay.enable(10,true)
        replay.accept(video,key,0,false)
        replay.accept(aac,byteArrayOf(4),100_000,true)
        replay.accept(aac.buildUpon().setChannelCount(1).build(),byteArrayOf(5),200_000,true)
        replay.accept(video,delta,1_000_000,false)
        assertEquals(1,replay.duration())
        assertTrue(requireNotNull(replay.snapshot()).hasAudio)
    }
}
