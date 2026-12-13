package myicsee.app.camera

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DiagnosticValuesTest {
    @Test fun storageFixture(){
        val result=DiagnosticValues.storage(JSONArray("""[{"Partition":[{"TotalSpace":"0x00001000","RemainSpace":"0x00000400"}]}]"""))
        assertEquals(4096L,result?.totalMb)
        assertEquals(1024L,result?.freeMb)
        assertNull(DiagnosticValues.storage(JSONArray("""[{"Partition":[{"TotalSpace":"0x1","RemainSpace":"0x2"}]}]""")))
    }
    @Test fun imageShape(){
        val root=JSONArray("""[[{"VideoColorParam":{"Brightness":50,"Acutance":3848}},{"VideoColorParam":{"Brightness":75}}]]""")
        assertEquals(50,DiagnosticValues.number(DiagnosticValues.image(root),"Brightness",0,100))
        assertNull(DiagnosticValues.image(JSONArray("""[[],[]]""")))
    }
    @Test fun recordingPatchPreservesSchedule(){
        val root=JSONArray("""[{"PreRecord":5,"PacketLength":5,"RecordMode":"ConfigRecord","Mask":[["0x7"]]}]""")
        val edited=DvripSmartField.PRE_RECORD.patch(root,5,10) as JSONArray
        assertEquals(10,edited.getJSONObject(0).getInt("PreRecord"))
        assertEquals(5,root.getJSONObject(0).getInt("PreRecord"))
        assertEquals("ConfigRecord",edited.getJSONObject(0).getString("RecordMode"))
        assertEquals(root.getJSONObject(0).getJSONArray("Mask").toString(),edited.getJSONObject(0).getJSONArray("Mask").toString())
        assertNull(DvripSmartField.PRE_RECORD.patch(root,4,10))
        assertNull(DvripSmartField.FILE_LENGTH.patch(root,5,121))
    }
}
