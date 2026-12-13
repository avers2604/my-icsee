package myicsee.app.camera;
import org.junit.Test;
import static org.junit.Assert.*;
public class CameraLensPairTest {
    @Test public void rejectsSameHostEndpointAndSourceAliases(){
        CameraProfile p=CameraProfile.of(CameraProfile.newId(),"Camera","rtsp://192.168.1.10/main","user","pass")
            .withOnvif("http://192.168.1.10/onvif/device_service","main");
        assertNotNull(p);
        assertNull(p.withSecondLens("one","one","rtsp://192.168.1.10/sub","sub"));
        assertNull(p.withSecondLens("one","two","rtsp://192.168.1.11/main","second"));
        assertNull(p.withSecondLens("one","two","rtsp://192.168.1.10/main","second"));
        CameraProfile pair=p.withSecondLens("one","two","rtsp://192.168.1.10/second","second");
        assertNotNull(pair);assertTrue(pair.hasSecondLens());
        assertEquals("second",pair.secondLens().profileToken);
        assertEquals("user",pair.secondLens().user);
        assertFalse(p.hasSecondLens());
    }
}
