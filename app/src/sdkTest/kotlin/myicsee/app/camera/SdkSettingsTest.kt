package myicsee.app.camera

import myicsee.app.R
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SdkSettingsTest {
    private fun response(section: SdkSection, value: Any, channel: Int = 1): JSONObject {
        val key = section.nameAt(channel)
        return JSONObject().put("Name", key).put("Ret", 100).put(key, value)
    }

    private fun snapshot(section: SdkSection, value: Any) =
        checkNotNull(SdkSnapshot.read(section, 1, response(section, value).toString()))

    @Test fun wrongChannelRejectionOrMissingNameCannotGrantAWritableControl() {
        val section = SdkSection.TRACK
        val body = JSONObject().put("Enable", 1)
        assertEquals("Detect.DetectTrack.[1]", section.nameAt(1))
        assertNull(SdkSnapshot.read(section, 1, response(section, body, 0).toString()))
        assertNull(SdkSnapshot.read(section, 1, response(section, body).put("Ret", 101).toString()))
        val unnamed = response(section, body).also { it.remove("Name") }
        val state = checkNotNull(SdkSnapshot.read(section, 1, unnamed.toString()))
        val field = state.fields(null).single()
        assertFalse(field.writable)
        assertNull(state.change(field, 0, null))
        assertNull(SdkSnapshot.read(section, 1, "x".repeat(SdkSnapshot.MAX_BYTES + 1)))
    }

    @Test fun freshValueAndExactReadbackAreRequiredAndNeighborsArePreserved() {
        val section = SdkSection.TRACK
        val state = snapshot(section, JSONObject().put("Enable", 1).put("ReturnTime", 40))
        val expected = state.fields(null).single { it.title == R.string.smart_field_return }
        val changed = snapshot(section, JSONObject().put("ReturnTime", 41))
        assertNull(changed.change(expected, 60, null))
        assertNull(state.change(expected, 40, null))
        assertNull(state.change(expected, 0, null))
        val wire = checkNotNull(state.change(expected, 60, null))
        val payload = JSONObject(wire)
        assertFalse(payload.has("Ret"))
        assertEquals(1, payload.getJSONObject(section.nameAt(1)).getInt("Enable"))
        assertEquals(40, (state.data as JSONObject).getInt("ReturnTime"))
        assertTrue(state.verifies(wire, expected, 60, null))
        assertFalse(state.verifies(wire, expected, 70, null))
        assertFalse(state.verifies(wire.replace(".[1]", ".[0]"), expected, 60, null))
    }

    @Test fun togglingOnlyExistingPerimeterKeepsLineAndCoordinates() {
        val section = SdkSection.PERSON
        val rules = JSONArray("""[{"RuleType":0,"Enable":true},{"RuleType":1,"Enable":false,"RuleRegion":{"X":4}}]""")
        val state = snapshot(section, JSONObject().put("PedRules", rules))
        val area = state.fields(null).single { it.title == R.string.sdk24_area }
        assertEquals(2, area.slot)
        val wire = JSONObject(checkNotNull(state.change(area, 1, null)))
        val updates = wire.getJSONObject(section.nameAt(1)).getJSONArray("PedRules")
        assertTrue(updates.getJSONObject(0).getBoolean("Enable"))
        assertTrue(updates.getJSONObject(1).getBoolean("Enable"))
        assertEquals(4, updates.getJSONObject(1).getJSONObject("RuleRegion").getInt("X"))
    }

    @Test fun brightnessRequiresExplicitAbilityAndOnlyKnownLampStatesAreWritable() {
        val state = snapshot(SdkSection.LIGHT, JSONObject("""{"Brightness":31,"WorkMode":"Other"}"""))
        val field = state.fields(null).single()
        assertFalse(field.writable)
        val abilities = DvripAlarmAbilities(JSONObject("""{"OtherFunction":{"SupportCameraWhiteLight":true}}"""))
        val confirmed = state.fields(abilities).single()
        assertNull(state.change(confirmed, 10, null))
        assertNotNull(state.change(confirmed, 10, abilities))
        val lamp = snapshot(SdkSection.LIGHT, JSONObject("""{"WorkMode":"Close"}"""))
        val on = checkNotNull(lamp.change(lamp.fields(null).single(), 1, null))
        assertEquals("Open", JSONObject(on).getJSONObject(SdkSection.LIGHT.nameAt(1)).getString("WorkMode"))
    }

    @Test fun schedulesShowValidatedIntervalsAndNetworkDetailsNeverLeaveTheParser() {
        val network = snapshot(SdkSection.NETWORK, JSONObject("""{"Enable":true,"HostIP":"hidden","Interface":"secret"}"""))
        assertTrue(network.fields(null).isEmpty())
        assertEquals("#1  ✓", network.observations().single().second)
        val table = JSONArray()
        repeat(7) { table.put(JSONArray().put("1 01:02:03-04:05:06").put("garbage")) }
        val state = snapshot(SdkSection.RECORD, JSONObject().put("TimeSection", table))
        assertTrue(state.observations().isEmpty())
        table.put(0, JSONArray().put("1 01:02:03-04:05:06"))
        val valid = snapshot(SdkSection.RECORD, JSONObject().put("TimeSection", table))
        assertEquals("#1  01:02:03–04:05:06", valid.observations().single().second)
    }

    @Test fun imageEditPreservesOtherTimeSectionsAndRefusesMultipleUnscopedChannels() {
        val image = JSONArray("""[{"VideoColorParam":{"Brightness":20}},{"VideoColorParam":{"Brightness":40}}]""")
        val state = snapshot(SdkSection.IMAGE, image)
        val wire = JSONObject(checkNotNull(state.change(state.fields(null).single(), 33, null)))
        val rows = wire.getJSONArray(SdkSection.IMAGE.nameAt(1))
        assertEquals(33, rows.getJSONObject(0).getJSONObject("VideoColorParam").getInt("Brightness"))
        assertEquals(40, rows.getJSONObject(1).getJSONObject("VideoColorParam").getInt("Brightness"))
        assertTrue(snapshot(SdkSection.TRACK, JSONArray("""[{"Enable":1},{"Enable":0}]""")).fields(null).isEmpty())
    }

    @Test fun schedulePreservesMasksAndOtherDaysAndRejectsChangedMaskOrOverlap() {
        val section = SdkSection.RECORD
        val times = JSONArray()
        val flags = JSONArray()
        repeat(7) {
            times.put(JSONArray().put("1 01:00:00-03:00:00").put("1 04:00:00-09:00:00"))
            flags.put(JSONArray().put("0x01").put("0x06"))
        }
        val record = JSONObject().put("TimeSection", times).put("Mask", flags)
        val state = snapshot(section, record)
        val field = state.fields(null).single { it.title == R.string.sdk24_end_time && it.slot == 1 }
        assertNull(state.change(field, 4 * 3600 + 1, null))
        assertNull(state.change(field, 3600, null))
        val wire = checkNotNull(state.change(field, 4 * 3600, null))
        val result = JSONObject(wire).getJSONObject(section.nameAt(1))
        assertEquals(flags.toString(), result.getJSONArray("Mask").toString())
        assertEquals("1 01:00:00-04:00:00", result.getJSONArray("TimeSection").getJSONArray(0).getString(0))
        assertEquals(times.get(1).toString(), result.getJSONArray("TimeSection").get(1).toString())
        flags.getJSONArray(0).put(0, "0x0F")
        assertNull(snapshot(section, record).change(field, 4 * 3600, null))
    }
}
