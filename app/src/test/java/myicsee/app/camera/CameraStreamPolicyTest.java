package myicsee.app.camera;
import org.junit.Test;
import java.net.URI;
import static org.junit.Assert.*;
public class CameraStreamPolicyTest {
    private CameraProfile camera(String user,String pass){
        return CameraProfile.of(CameraProfile.newId(),"Camera","rtsp://192.168.1.9:8554/sub?channel=1",user,pass);
    }
    @Test public void restrictsSocketDestination(){
        CameraProfile p=camera("viewer","secret");
        assertTrue(CameraStreamPolicy.allows(p,"192.168.1.9",8554));
        assertFalse(CameraStreamPolicy.allows(p,"192.168.1.10",8554));
        assertFalse(CameraStreamPolicy.allows(p,"192.168.1.9",554));
        assertFalse(CameraStreamPolicy.allows(p,"camera.local",8554));
    }
    @Test public void safelyEncodesCredentialsWithoutChangingEndpoint(){
        URI uri=URI.create(CameraStreamPolicy.playbackUri(camera("view@er","p:a@ss /?")));
        assertEquals("view@er:p:a@ss /?",uri.getUserInfo());
        assertEquals("192.168.1.9",uri.getHost());assertEquals("/sub",uri.getPath());
        assertEquals("channel=1",uri.getQuery());
        assertNull(CameraStreamPolicy.playbackUri(camera("bad:user","secret")));
        assertNull(CameraStreamPolicy.playbackUri(camera("","secret")));
        assertEquals(camera("","").endpoint,CameraStreamPolicy.playbackUri(camera("","")));
    }
}
