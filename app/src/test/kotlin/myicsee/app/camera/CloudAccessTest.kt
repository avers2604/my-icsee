package myicsee.app.camera

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAccessTest {
    private val sample = "0123456789abcdef"

    @Test
    fun acceptsOnlySingleIdentifiers() {
        assertEquals(sample, XmSerial.fromQr(" ${sample.uppercase()} "))
        assertEquals(sample, XmSerial.fromQr("""{"SN":"$sample"}"""))
        assertEquals(sample, XmSerial.fromQr("icsee://device?deviceId=$sample"))
        assertEquals(sample, XmSerial.fromQr("https://example.test/scan?sn=$sample"))
        listOf(
            "",
            sample.dropLast(1),
            "0".repeat(16),
            "1".repeat(700),
            "https://example.test/?sn=$sample&password=test",
            "https://user@example.test/?sn=$sample",
            "https://example.test/?sn=$sample&sn=$sample",
            "file:///test?sn=$sample",
            """{"sn":"$sample","password":"ignore"}""",
            "rtsp://example.test/$sample",
        ).forEach { assertNull(XmSerial.fromQr(it)) }
    }

    @Test
    fun readsSyntheticQrAndRefusesUnrelatedData() {
        fun read(
            value: String,
            invert: Boolean = false,
        ): String? {
            val bits = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 240, 240)
            val pixels = IntArray(240 * 240) { if (bits[it % 240, it / 240] != invert) 0 else -1 }
            return CloudQr.decode(pixels, 240, 240)
        }
        assertEquals(sample, read(sample))
        assertEquals(sample, read(sample, true))
        assertNull(read("https://example.test"))
        assertNull(CloudQr.decode(intArrayOf(), 1, 1))
    }

    @Test
    fun consentAndChannelAreBoundedAndRedacted() {
        val link = checkNotNull(CloudLink.create(sample, 63, true))
        val restored = checkNotNull(CloudLink.decode(link.encode()))
        assertEquals(sample, restored.serial)
        assertEquals(63, restored.channel)
        assertTrue(restored.auto)
        assertFalse(restored.toString().contains(sample))
        assertFalse(CloudTarget(sample, "user", "secret", 0).toString().contains("secret"))
        assertNull(CloudLink.create(sample, -1, false))
        assertNull(CloudLink.create(sample, 64, false))
        assertNull(CloudLink.decode("1|$sample|0|yes".toByteArray()))
        assertNull(CloudLink.decode(link.encode() + 0.toByte()))
        assertNull(CloudLink.decode("2|$sample|0|true".toByteArray()))
    }

    @Test
    fun noCloudWithoutConsentOrWithPinnedVpnEvenWhenTunnelDrops() {
        for (mask in 0..31) {
            fun bit(n: Int) = mask and (1 shl n) != 0
            val allowed = CloudRouter.eligible(bit(0), bit(1), bit(2), bit(3), bit(4))
            assertEquals("route $mask", mask == 19, allowed)
        }
    }

    @Test
    fun onlyDenialsLockOtherViewersAndEachAttemptEndsExactlyOnce() {
        var time = 0L
        val gate = CloudLogin { time }
        val session = checkNotNull(gate.begin(sample))
        assertNull(gate.begin(sample))
        session.end(true)
        session.end(false)
        time = 299999
        assertNull(gate.begin(sample))
        time++
        val accepted = checkNotNull(gate.begin(sample))
        accepted.end(false)
        checkNotNull(gate.begin(sample)).end(false)
    }
}
