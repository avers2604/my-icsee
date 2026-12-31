package myicsee.app.camera

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34, 35])
class PtzBinding28AndroidTest {
    @Test
    fun replacingLensOrMotorCannotReuseAnOlderApproval() {
        val app = RuntimeEnvironment.getApplication()
        val camera = checkNotNull(
            CameraProfile.of(CameraProfile.newId(), "Pair", "rtsp://192.168.9.4/1", "", "")
                ?.withOnvif("http://192.168.9.4/onvif/device_service", "main"),
        )
        fun binding(source: String, lens: Int) =
            PtzPairBinding(PtzCalibration(app, camera.id), camera, source, lens)
        val first = binding("source1", 0)
        val second = binding("source2", 1)
        val key = PtzCalibration.tag("onvif", "motor", "source1")
        assertFalse(first.assigned())
        first.confirm(key)
        assertTrue(binding("source1", 0).matches(key))
        assertFalse(binding("source1", 1).matches(key))
        assertFalse(binding("source2", 0).matches(key))
        assertFalse(second.assigned())
        assertFalse(first.matches(PtzCalibration.tag("onvif", "other", "source1")))
        second.confirm("another")
        first.forget()
        assertFalse(first.assigned())
        assertTrue(second.matches("another"))
        PtzCalibration.forget(app, camera.id)
        assertFalse(second.assigned())
    }
}
