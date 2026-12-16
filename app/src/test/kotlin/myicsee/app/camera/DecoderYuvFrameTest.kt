package myicsee.app.camera

import android.media.MediaFormat
import myicsee.core.YuvColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DecoderYuvFrameTest {
    @Test fun explicitSdrColorOnly() {
        val sdr = MediaFormat.COLOR_TRANSFER_SDR_VIDEO
        val full = MediaFormat.COLOR_RANGE_FULL
        val limited = MediaFormat.COLOR_RANGE_LIMITED
        for (standard in listOf(MediaFormat.COLOR_STANDARD_BT601_PAL, MediaFormat.COLOR_STANDARD_BT601_NTSC)) {
            assertEquals(YuvColor.BT601_FULL, decoderYuvColor(standard, full, sdr))
            assertEquals(YuvColor.BT601_LIMITED, decoderYuvColor(standard, limited, sdr))
        }
        assertEquals(YuvColor.BT709_FULL, decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, full, sdr))
        assertEquals(YuvColor.BT709_LIMITED, decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, limited, sdr))
        assertNull(decoderYuvColor(MediaFormat.COLOR_STANDARD_BT2020, full, sdr))
        assertNull(decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, full, MediaFormat.COLOR_TRANSFER_ST2084))
        assertNull(decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, full, MediaFormat.COLOR_TRANSFER_HLG))
        assertNull(decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, 0, sdr))
        assertNull(decoderYuvColor(0, full, sdr))
        assertNull(decoderYuvColor(MediaFormat.COLOR_STANDARD_BT709, full, 0))
    }
}
