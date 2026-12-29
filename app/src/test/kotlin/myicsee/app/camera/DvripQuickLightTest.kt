package myicsee.app.camera

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DvripQuickLightTest {
    private val source =
        JSONObject(
            """{"OneKeyOpenWL":false,"WhiteLight":{"WorkMode":"Auto","Brightness":42},""" +
                """"OpenDNC":true,"DayNightSwitch":[{"SwitchMode":3}],"Unknown":[null,"001"]}""",
        )

    private fun system(flag: Any) = JSONObject().put("OtherFunction", JSONObject().put("OneKeyOpenWL", flag))

    @Test
    fun keepsModeAndAllOtherSettingsInSingleObjectOrArray() {
        for (root in listOf(source, JSONArray().put(source))) {
            val changed = DvripQuickLight.patch(root, false, 1, system(true))
            assertEquals(root.javaClass, changed?.javaClass)
            assertEquals(false, DvripQuickLight.value(root))
            assertEquals(true, DvripQuickLight.value(changed))
            val light = DvripLightingStatus.channel(changed)!!
            assertEquals("Auto", light.getJSONObject("WhiteLight").getString("WorkMode"))
            assertTrue(light.getBoolean("OpenDNC"))
            assertEquals(3, light.getJSONArray("DayNightSwitch").getJSONObject(0).getInt("SwitchMode"))
            assertEquals("001", light.getJSONArray("Unknown").getString(1))
            val original = DvripQuickLight.patch(changed, true, 1, system(1))
            assertEquals(source.toString(), DvripLightingStatus.channel(original).toString())
        }
    }

    @Test
    fun requiresCurrentBooleanSingleChannelAndExplicitSupport() {
        for (flag in listOf(false, 0, "0", "true", 1.0, JSONObject.NULL)) {
            assertFalse(DvripQuickLight.supported(1, system(flag)))
        }
        for (count in listOf(null, 0, 2, 64)) {
            assertNull(DvripQuickLight.patch(source, false, count, system(true)))
        }
        assertFalse(DvripQuickLight.supported(1, null))
        assertFalse(DvripQuickLight.supported(1, JSONObject("""{"OtherFunction":{"SupportCameraWhiteLight":1}}""")))
        assertNull(DvripQuickLight.patch(JSONArray().put(source).put(source), false, 1, system(true)))
        assertNull(DvripQuickLight.patch(source, true, 1, system(true)))
        for (bad in listOf("false", 0, 1, JSONObject.NULL)) {
            assertNull(DvripQuickLight.patch(JSONObject().put("OneKeyOpenWL", bad), false, 1, system(true)))
        }
    }

    @Test
    fun keepsOldModeAsAnIndependentAction() {
        val both = JSONObject("""{"OneKeyOpenWL":false,"WhiteLight":{"WorkMode":"Open"}}""")
        assertNull(DvripLightingStatus.from(null, both).quickWhite)
        val status = DvripLightingStatus.from(null, both, true)
        assertEquals(false, status.quickWhite)
        assertEquals("Open", status.white)
        assertEquals(false, DvripQuickLight.value(DvripWhiteLight.patch(both, "Open", "Close")))
        assertEquals("Open", DvripWhiteLight.mode(DvripQuickLight.patch(both, false, 1, system(true))))
    }

    @Test
    fun encodesOnlyAValidatedParamExWrite() {
        val packet = DvripLightingWire.encodeQuickWhiteWrite(7, source, false, 1, system(true))
        val data = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(4, data.getInt(8))
        assertEquals(1040, data.getShort(14).toInt())
        val envelope = JSONObject(String(packet, 20, packet.size - 22, Charsets.UTF_8))
        assertEquals("Camera.ParamEx", envelope.getString("Name"))
        assertTrue(envelope.getJSONObject("Camera.ParamEx").getBoolean("OneKeyOpenWL"))
        assertThrows(IOException::class.java) {
            DvripLightingWire.encodeQuickWhiteWrite(7, source, false, 2, system(true))
        }
        assertThrows(IOException::class.java) {
            DvripLightingWire.encodeQuickWhiteWrite(0, source, false, 1, system(true))
        }
        assertThrows(IOException::class.java) {
            DvripLightingWire.encodeQuickWhiteWrite(7, source, true, 1, system(true))
        }
        assertThrows(IOException::class.java) {
            DvripLightingWire.encodeQuickWhiteWrite(7, source, false, 1, system(false))
        }
        assertThrows(IOException::class.java) {
            DvripLightingWire.encode(7, 4, 1040, envelope.toString())
        }
    }

    @Test
    fun acceptsOnlyExpectedSequenceNumbersForCapabilityReadAndConfirmation() {
        fun packet(bytes: ByteArray, seq: Int, id: Int) {
            val request = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(seq, request.getInt(8))
            assertEquals(id - 1, request.getShort(14).toInt())
            request.putShort(14, id.toShort())
            val result = DvripLightingWire.read(ByteArrayInputStream(bytes), id, seq)
            assertEquals(7, result.session)
            assertThrows(IOException::class.java) {
                DvripLightingWire.read(ByteArrayInputStream(bytes), id, seq + 1)
            }
        }
        packet(DvripLightingWire.encodeDiagnosticInfo(7, false, 3), 3, 1021)
        packet(DvripLightingWire.encodeAbility(7, 4), 4, 1361)
        packet(DvripLightingWire.encodeAbility(7, 2), 2, 1361)
        packet(DvripLightingWire.encodeQuickWhiteWrite(7, source, false, 1, system(true)), 4, 1041)
        packet(DvripLightingWire.encode(7, 5, 1042, "{}"), 5, 1043)
        assertThrows(IOException::class.java) { DvripLightingWire.encodeDiagnosticInfo(7, true, 3) }
        assertThrows(IOException::class.java) { DvripLightingWire.encodeDiagnosticInfo(7, false, 2) }
        assertThrows(IOException::class.java) { DvripLightingWire.encodeAbility(7, 3) }
    }
}
