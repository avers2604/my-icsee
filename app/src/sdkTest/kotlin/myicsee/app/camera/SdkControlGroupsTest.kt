package myicsee.app.camera

import myicsee.app.R
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SdkControlGroupsTest {
    private fun state(section: SdkSection, input: String): SdkSnapshot {
        val key = section.nameAt(2)
        val reply = JSONObject().put("Name", key).put(key, JSONObject(input))
        return checkNotNull(SdkSnapshot.read(section, 2, reply.toString()))
    }

    @Test fun everyPanelIsReachableExactlyOnce() {
        val sections = settingsGroups.flatMap { it.second }
        assertEquals(SdkSection.entries.toSet(), sections.toSet())
        assertEquals(SdkSection.entries.size, sections.size)
    }

    @Test fun onlyTimeOverlayChangesAndUnknownFlagsRemainHidden() {
        val group = SdkSection.OVERLAYS
        val input = """{"TimeTitleAttribute":{"EncodeBlend":true,"PreviewBlend":"0","RelativePos":[2,1]},"Covers":[{"Enable":true}],"ChannelTitleAttribute":{"PreviewBlend":true}}"""
        val before = state(group, input)
        val fields = before.fields(null)
        assertEquals(2, fields.size)
        val clock = fields.single { it.title == R.string.camera26_clock_stream }
        val payload = checkNotNull(before.change(clock, 0, null))
        assertTrue(before.verifies(payload, clock, 0, null))
        val row = JSONObject(payload).getJSONObject(group.nameAt(2))
        assertTrue(row.getJSONArray("Covers").getJSONObject(0).getBoolean("Enable"))
        assertTrue(row.getJSONObject("ChannelTitleAttribute").getBoolean("PreviewBlend"))
        assertEquals("[2,1]", row.getJSONObject("TimeTitleAttribute").getJSONArray("RelativePos").toString())
        assertNull(before.change(clock, 2, null))
    }

    @Test fun onlyKnownBooleanAlarmIsWritableAndOtherActionsRemainIntact() {
        for (group in listOf(SdkSection.BLIND, SdkSection.LOSS)) {
            assertTrue(state(group, """{"Enable":1}""").fields(null).isEmpty())
            val before = state(group, """{"Enable":false,"EventHandler":{"RecordEnable":true}}""")
            val field = before.fields(null).single()
            val wire = checkNotNull(before.change(field, 1, null))
            assertTrue(before.verifies(wire, field, 1, null))
            assertTrue(JSONObject(wire).getJSONObject(group.nameAt(2)).getJSONObject("EventHandler").getBoolean("RecordEnable"))
            assertNull(state(group, """{"Enable":true}""").change(field, 1, null))
        }
    }
}
