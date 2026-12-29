package myicsee.app.camera

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.rtsp.RtpPayloadFormat
import androidx.media3.exoplayer.rtsp.reader.DefaultRtpPayloadReaderFactory
import androidx.media3.exoplayer.source.SampleQueue
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.TrackOutput
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/** Exercise Media3's RTSP parsers in memory, without connecting to a camera or opening a decoder. */
@OptIn(markerClass = [UnstableApi::class])
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class MediaCompatibilityAndroidTest {
    @Test
    fun encodedAtSignsStayInCredentialsAndOutOfTheRequestAddress() {
        val endpoint = "rtsp://192.168.8.23:8554/main?channel=1"
        val camera =
            checkNotNull(CameraProfile.of(CameraProfile.newId(), "Test", endpoint, "user@example", "test@1:2%"))
        val uri = Uri.parse(checkNotNull(CameraStreamPolicy.playbackUri(camera)))
        // RtspClient uses this package-private helper to build the request URI and the auth challenge response.
        val util = Class.forName("androidx.media3.exoplayer.rtsp.RtspMessageUtil")
        val input = ReflectionHelpers.ClassParameter.from(Uri::class.java, uri)
        val auth = checkNotNull(ReflectionHelpers.callStaticMethod<Any>(util, "parseUserInfo", input))
        val request = ReflectionHelpers.callStaticMethod<Uri>(util, "removeUserInfo", input)
        assertTrue(ReflectionHelpers.getField<String>(auth, "username") == camera.user)
        assertTrue(ReflectionHelpers.getField<String>(auth, "password") == camera.password)
        assertTrue(request.userInfo == null)
        assertTrue(request.toString() == endpoint)
        assertTrue(CameraStreamPolicy.allows(camera, request.host, request.port))
        val clean = ReflectionHelpers.ClassParameter.from(Uri::class.java, request)
        assertNull(ReflectionHelpers.callStaticMethod<Any?>(util, "parseUserInfo", clean))
    }

    @Test
    fun hevcAggregationPacketProducesOneKeyFrameWithTwoAnnexBUnits() {
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265).build()
        val payload = RtpPayloadFormat(format, 96, 90_000, emptyMap(), RtpPayloadFormat.RTP_MEDIA_H265)
        val reader = checkNotNull(DefaultRtpPayloadReaderFactory().createPayloadReader(payload))
        val queue = SampleQueue.createWithoutDrm(DefaultAllocator(true, 64))
        val output =
            object : ExtractorOutput by ExtractorOutput.PLACEHOLDER {
                override fun track(
                    id: Int,
                    type: Int,
                ): TrackOutput {
                    assertEquals(C.TRACK_TYPE_VIDEO, type)
                    return queue
                }
            }
        try {
            reader.createTracks(output, 0)
            reader.onReceivingFirstPacket(90_000L, 7)
            // RFC 7798 type 48 with two length-prefixed synthetic NAL units (AUD and IDR).
            val packet = byteArrayOf(0x60, 1, 0, 3, 0x46, 1, 0x10, 0, 4, 0x26, 1, 0x21, 0x22)
            reader.consume(ParsableByteArray(packet), 90_000L, 7, true)
            assertEquals(1, queue.writeIndex)
            val holder = FormatHolder()
            val buffer = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
            assertEquals(C.RESULT_FORMAT_READ, queue.read(holder, buffer, 0, false))
            assertEquals(C.RESULT_BUFFER_READ, queue.read(holder, buffer, 0, false))
            assertTrue(buffer.isKeyFrame)
            buffer.flip()
            val data = checkNotNull(buffer.data)
            val bytes = ByteArray(data.remaining())
            data.get(bytes)
            val expected = byteArrayOf(0, 0, 0, 1, 0x46, 1, 0x10, 0, 0, 0, 1, 0x26, 1, 0x21, 0x22)
            assertArrayEquals(expected, bytes)
        } finally {
            queue.release()
        }
    }
}
