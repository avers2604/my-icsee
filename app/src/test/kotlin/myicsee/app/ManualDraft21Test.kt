package myicsee.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Only the in-memory address draft. No discovery, saved credentials or network clients. */
class ManualDraft21Test {
    @Test
    fun changingProtocolKeepsOnlyTheValidatedLocalIp() {
        val draft = ManualDraft()
        draft.change("192.168.8.23:8899")
        draft.select(EntryMode.X3)
        assertEquals("192.168.8.23", draft.raw)
        var chosen: String? = null
        draft.next { camera, stream ->
            assertNull(camera)
            chosen = stream
        }
        assertEquals("rtsp://192.168.8.23:554/1", chosen)
        draft.select(EntryMode.RTSP)
        assertEquals("rtsp://192.168.8.23:554/", draft.raw)
        draft.change("rtsp://192.168.8.23:8554/live")
        draft.select(EntryMode.ONVIF)
        assertEquals("192.168.8.23", draft.raw)
    }

    @Test
    fun invalidUrlCannotBeReusedWhenChangingProtocol() {
        val draft = ManualDraft()
        for (invalid in listOf(
            "rtsp://user:example@192.168.8.23/live",
            "rtsp://192.168.8.23/live?token=example",
            "rtsp://camera.local/live",
            "rtsp://127.0.0.1/live",
            "rtsp://192.168.8.23/" + "a".repeat(513),
        )) {
            draft.select(EntryMode.RTSP)
            draft.change(invalid)
            draft.next { _, _ -> fail("Invalid stream was accepted") }
            assertTrue(draft.invalid)
            draft.select(EntryMode.X3)
            assertEquals("", draft.raw)
            assertFalse(draft.invalid)
        }
    }

    @Test
    fun editingAfterAnErrorDoesNotSubmitUntilConfirmed() {
        val draft = ManualDraft()
        draft.change("10.0.0.3:65536")
        var count = 0
        draft.next { _, _ -> count++ }
        assertTrue(draft.invalid)
        draft.change("10.0.0.3:8899")
        assertFalse(draft.invalid)
        assertEquals(0, count)
        draft.next { camera, stream ->
            count++
            assertNull(stream)
            assertEquals("http://10.0.0.3:8899/onvif/device_service", camera?.service)
        }
        assertEquals(1, count)
    }
}
