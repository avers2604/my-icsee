package myicsee.app.camera

import myicsee.app.R
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SdkDeviceDetailsTest {
    private fun read(section: SdkSection, data: String, named: Boolean = true): SdkSnapshot {
        val key = section.nameAt(1)
        val envelope = JSONObject().put("Ret", 100).put(key, JSONObject(data))
        if (named) envelope.put("Name", key)
        return checkNotNull(SdkSnapshot.read(section, 1, envelope.toString()))
    }

    @Test fun onlyValidatedCameraInformationSurvives() {
        val snapshot = read(SdkSection.SYSTEM, """{
            "DeviceModel":"X3-WQ-B","SoftWareVersion":"V5.00.R02.000739A0","HardWareVersion":"V1.0",
            "SerialNo":"private-value","VideoInChannel":1,"DigChannel":1,"Mac":"private-address","Pid":"vendor-id"
        }""")
        assertTrue(snapshot.fields(null).isEmpty())
        assertEquals(
            listOf(
                R.string.diag_model to "X3-WQ-B", R.string.diag_firmware to "V5.00.R02.000739A0",
                R.string.diag_hardware to "V1.0", R.string.diag_channels to "2",
            ),
            snapshot.observations(),
        )
        assertFalse(snapshot.data.toString().contains("private"))
        assertFalse(snapshot.data.toString().contains("vendor-id"))
    }

    @Test fun rejectIdentifierLikeValuesAndMalformedCounts() {
        val state = read(SdkSection.SYSTEM, """{
            "DeviceModel":"0123456789abcdef","SoftWareVersion":"10.12.13.14","HardWareVersion":"AA-BB-CC-00-11-22",
            "VideoInChannel":64,"DigChannel":2
        }""")
        assertTrue(state.observations().isEmpty())
        assertEquals("{}", state.data.toString())
        assertTrue(read(SdkSection.SYSTEM, """{"DeviceModel":"same-name","SerialNo":"same-name"}""").observations().isEmpty())
    }

    @Test fun profilesRemainReadOnlyAndNeverDisplayDisabledVideoParameters() {
        val state = read(SdkSection.STREAMS, """{
            "MainFormat":{"VideoEnable":true,"AudioEnable":false,
                "Video":{"Compression":"H.265","Resolution":"1920*1080","FPS":25,"Other":"hidden"}},
            "ExtraFormat":{"VideoEnable":false,"AudioEnable":true,
                "Video":{"Compression":"H.264","FPS":15}},"SnapFormat":{"Other":"hidden"}
        }""")
        val values = state.observations().toMap()
        assertTrue(state.fields(null).isEmpty())
        assertEquals("H.265 · 1920*1080 · 25 FPS", values[R.string.sdk25_main_format])
        assertEquals("−", values[R.string.sdk25_main_audio])
        assertEquals("✓", values[R.string.sdk25_sub_audio])
        assertEquals("−", values[R.string.sdk25_sub_video])
        assertNull(values[R.string.sdk25_sub_format])
        assertFalse(state.data.toString().contains("hidden"))
    }

    @Test fun malformedStreamValuesAndWrongChannelAreIgnored() {
        val state = read(SdkSection.STREAMS, """{
            "MainFormat":{"VideoEnable":true,"AudioEnable":"1",
                "Video":{"Compression":"http://bad","Resolution":"\n", "FPS":-5}},
            "ExtraFormat":{"VideoEnable":"bad","Video":{"Compression":"H.264","FPS":25}}
        }""")
        assertEquals(listOf(R.string.sdk25_main_video to "✓"), state.observations())
        assertNull(SdkSnapshot.read(SdkSection.STREAMS, 1, """{"Name":"Simplify.Encode.[0]","Simplify.Encode.[0]":{}}"""))
    }

    @Test fun orientationUsesOnlyExistingFlagsAndRejectsStaleReads() {
        val section = SdkSection.ORIENTATION
        val data = """{"PictureFlip":"0x00000000","PictureMirror":"0x00000001","DncThr":30}"""
        val before = read(section, data)
        val field = before.fields(null).single { it.title == R.string.sdk25_flip }
        val update = checkNotNull(before.change(field, 1, null))
        assertTrue(before.verifies(update, field, 1, null))
        val value = JSONObject(update).getJSONObject("Camera.Param.[1]")
        assertEquals("0x00000001", value.getString("PictureFlip"))
        assertEquals("0x00000001", value.getString("PictureMirror"))
        assertEquals(30, value.getInt("DncThr"))
        assertNull(read(section, value.toString()).change(field, 1, null))
        assertNull(read(section, data, named = false).change(field, 1, null))
        assertTrue(read(section, """{"PictureMirror":"0x00000002","PictureFlip":true}""").fields(null).isEmpty())
    }
}
