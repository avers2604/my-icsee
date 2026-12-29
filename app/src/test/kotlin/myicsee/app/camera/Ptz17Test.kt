package myicsee.app.camera

import myicsee.app.camera.OnvifMediaCodec.Direction
import myicsee.app.camera.OnvifMediaCodec.Operation
import myicsee.app.camera.OnvifMediaCodec.Preset
import myicsee.app.camera.OnvifMediaCodec.Profile
import myicsee.app.camera.OnvifMediaCodec.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class Ptz17Test {
    private fun soap(body: String): ByteArray =
        (
            "<s:Envelope xmlns:s=\"${OnvifMediaCodec.SOAP}\" xmlns:p=\"${OnvifMediaCodec.PTZ}\" " +
                "xmlns:t=\"${OnvifMediaCodec.TT}\"><s:Body>$body</s:Body></s:Envelope>"
        ).toByteArray()

    private fun options(
        limit: String,
        seconds: Int,
    ): ByteArray =
        soap(
            "<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions><t:Spaces>" +
                "<t:ContinuousPanTiltVelocitySpace><t:URI>${OnvifMediaCodec.VELOCITY}</t:URI>" +
                "<t:XRange><t:Min>-$limit</t:Min><t:Max>$limit</t:Max></t:XRange>" +
                "<t:YRange><t:Min>-1</t:Min><t:Max>1</t:Max></t:YRange>" +
                "</t:ContinuousPanTiltVelocitySpace></t:Spaces><t:PTZTimeout>" +
                "<t:Min>PT1S</t:Min><t:Max>PT${seconds}S</t:Max></t:PTZTimeout>" +
                "</p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>",
        )

    @Test
    fun speedRespectsBothAxesAndCameraDeadline() {
        val ptz = OnvifPtz()
        ptz.configure(null, simple = true)
        assertEquals(PanSpeed.NORMAL, ptz.speed)
        assertFalse(ptz.select(PanSpeed.HIGH))
        ptz.configure(options("0.3", 1), simple = false)
        assertEquals(listOf(PanSpeed.LOW), ptz.choices)
        assertEquals(Operation.PULSE, ptz.operation)
        assertFalse(ptz.select(PanSpeed.NORMAL))
        ptz.configure(options("1", 3), simple = false)
        assertTrue(ptz.select(PanSpeed.HIGH))
        assertEquals(Operation.HOLD, ptz.operation)
        ptz.configure(options("0.1", 3), simple = false)
        assertNull(ptz.operation)
    }

    @Test
    fun speedOnlyChangesVelocityNotStepOrTimeout() {
        val request =
            OnvifMediaCodec.request(
                Operation.HOLD,
                "m",
                "",
                "",
                null,
                Direction.LEFT,
                Step.PULSE,
                PanSpeed.LOW,
            )
        val held = String(request)
        assertTrue(held.contains("x=\"-0.18\" y=\"0.0\""))
        assertTrue(held.contains("<tptz:Timeout>PT3S"))
        val step =
            OnvifMediaCodec.request(
                Operation.RELATIVE,
                "m",
                "",
                "",
                null,
                Direction.UP,
                Step.SMALL,
                PanSpeed.HIGH,
            )
        assertTrue(String(step).contains("x=\"0.0\" y=\"0.05\""))
    }

    @Test
    fun neverSubstituteAMotorFromAnotherSource() {
        val sub = Profile("sub", "", "H264", 640, 480, "", "lensA")
        val zoom = Profile("zoom", "", "H264", 640, 480, "m", "lensA")
        val fixed = Profile("fixed", "", "H264", 640, 480, "n", "lensB")
        assertNull(OnvifPtz.selectedProfile(listOf(sub, zoom, fixed), "sub", "lensB"))
        assertSame(zoom, OnvifPtz.selectedProfile(listOf(sub, zoom, fixed), "sub", "lensA"))
        assertNull(OnvifPtz.selectedProfile(listOf(sub, fixed), "sub", "lensA"))
    }

    @Test
    fun setPresetNeverSpecifiesTokenAndValidatesNames() {
        val packet = String(OnvifMediaCodec.request(Operation.NEW_PRESET, "pan", "", "", "Door & hall"))
        assertTrue(packet.contains("<tptz:PresetName>Door &amp; hall</tptz:PresetName>"))
        assertFalse(packet.contains("PresetToken"))
        assertFalse(packet.contains("GotoPreset"))
        for (invalid in listOf("", "  ", "x".repeat(33), "line\nbreak")) {
            assertThrows(IOException::class.java) {
                OnvifMediaCodec.request(Operation.NEW_PRESET, "pan", "", "", invalid)
            }
        }
        val reply = soap("<p:SetPresetResponse><p:PresetToken>4</p:PresetToken></p:SetPresetResponse>")
        assertEquals("4", OnvifMediaCodec.createdPreset(reply))
        assertThrows(IOException::class.java) { OnvifMediaCodec.createdPreset(soap("<p:SetPresetResponse/>")) }
    }

    @Test
    fun duplicatePresetNameNeverTriggersAWrite() {
        val known = listOf(Preset("A", "Kitchen"))
        assertThrows(IOException::class.java) {
            PtzBookmarks.create("kitchen", { known }, { error("unexpected write") })
        }
        val id = "<p:Preset token=\"1\"/>"
        val response = soap("<p:GetPresetsResponse>$id$id</p:GetPresetsResponse>")
        assertThrows(IOException::class.java) { OnvifMediaCodec.presets(response, strict = true) }
    }

    @Test
    fun savingRequiresFreshReadAndExactConfirmationWithoutRetry() {
        val known = listOf(Preset("A", "Kitchen"))
        val next = known + Preset("B", "Door")
        var count = 0
        val verified =
            PtzBookmarks.create("Door", { if (count == 0) known else next }, {
                count++
                "B"
            })
        assertEquals(1, count)
        assertSame(next, verified)
        assertThrows(IOException::class.java) {
            PtzBookmarks.create("Other", { known }, {
                count++
                "C"
            })
        }
        assertEquals(2, count)
    }
}
