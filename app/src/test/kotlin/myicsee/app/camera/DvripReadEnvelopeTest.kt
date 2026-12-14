package myicsee.app.camera

import java.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DvripReadEnvelopeTest {
    private val section = DvripLightingWire.Section.TRACK
    private fun parse(json: String, sid: Int = 7, id: Int = 1043, seq: Int = 1) =
        DvripReadEnvelope.parse(DvripLightingWire.Frame(sid, seq, id, json), 7, section)

    @Test fun preservesUnknownFieldsAndExactWireTypes() {
        val json = """{"Name":"Detect.DetectTrack","SessionID":"0x00000007","Ret":100,"Detect.DetectTrack":{"Enable":1,"ReturnTime":30,"future":{"flag":true,"text":"001","items":[1,null]}},"Extra":false}"""
        val envelope = parse(json)
        assertEquals(100,envelope.ret)
        val root = assertNotNull(envelope.sectionValue as? JsonObject)
        assertEquals(JsonPrimitive(1),root["Enable"])
        val future = assertNotNull(root["future"] as? JsonObject)
        assertEquals(JsonPrimitive(true),future["flag"])
        assertEquals(JsonPrimitive("001"),future["text"])
        assertEquals(JsonPrimitive(false),envelope.raw["Extra"])
        assertEquals("DvripReadEnvelope(redacted)",envelope.toString())
        assertEquals(515,parse(json.replace("\"Ret\":100","\"Ret\":515")).ret)
    }

    @Test fun rejectsMismatchesCoercionAndDuplicates() {
        val valid = """{"Name":"Detect.DetectTrack","SessionID":"0x7","Ret":100}"""
        assertEquals(100,parse(valid).ret)
        for (replacement in listOf("\"100\"","true","null","100.0","1e2","2147483648","NaN")) {
            assertFailsWith<IOException> { parse(valid.replace("\"Ret\":100","\"Ret\":"+replacement)) }
        }
        assertFailsWith<IOException> { parse(valid.replace("\"0x7\"","7")) }
        assertFailsWith<IOException> { parse(valid.replace("\"0x7\"","\"0x8\"")) }
        assertFailsWith<IOException> { parse(valid.replace("Detect.DetectTrack","Detect.HumanDetection")) }
        assertFailsWith<IOException> { parse(valid.dropLast(1)+",\"Ret\":515}") }
        assertFailsWith<IOException> { parse(valid.dropLast(1)+",\"\\u0052et\":515}") }
        assertFailsWith<IOException> { parse(valid+"{}") }
        assertFailsWith<IOException> { parse(valid,sid=8) }
        assertFailsWith<IOException> { parse(valid,id=1041) }
        assertFailsWith<IOException> { parse(valid,seq=6) }
        assertTrue(parse(valid).sectionValue==null)
    }
}
