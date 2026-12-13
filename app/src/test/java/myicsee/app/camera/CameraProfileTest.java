package myicsee.app.camera;
import org.junit.Test;
import static org.junit.Assert.*;
public class CameraProfileTest {
    @Test public void acceptsOnlyNumericPrivateRtspWithoutEmbeddedCredentials(){
        assertTrue(CameraProfile.validEndpoint("rtsp://192.168.1.20:554/live/sub"));
        assertTrue(CameraProfile.validEndpoint("rtsp://10.2.3.4/sub?stream=1"));
        for(String bad:new String[]{"rtsp://8.8.8.8/live","rtsp://camera.local/live","rtsp://127.0.0.1/live",
            "rtsp://user:pass@192.168.1.2/live","rtsp://192.168.1.2:65536/live","rtsp://192.168.001.2/live",
            "rtsp://192.168.1.2/live#fragment","http://192.168.1.2/live","rtsp://192.168.1.2",
            "rtsp://192.168.1.2:/live","rtsp://169.254.1.2/live"})assertFalse(bad,CameraProfile.validEndpoint(bad));
    }
    @Test public void separateCredentialsAndPort(){
        CameraProfile p=CameraProfile.of(CameraProfile.newId(),"Камера","rtsp://192.168.1.2/sub","viewer","secret");
        assertNotNull(p);assertEquals(554,p.port());assertEquals("192.168.1.2",p.host());
        assertNull(CameraProfile.of("bad","Камера",p.endpoint,"",""));
        assertNull(CameraProfile.of(p.id,"",p.endpoint,"",""));
        assertNull(CameraProfile.of(p.id,"Camera",p.endpoint,"user","bad\npass"));
    }
}
