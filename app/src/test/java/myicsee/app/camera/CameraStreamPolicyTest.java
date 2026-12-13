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
    @Test public void nullArgumentsAndUnicodeCredentialsPreserveJavaContract(){
        CameraProfile p=camera("viewer","secret");
        assertFalse(CameraStreamPolicy.allows(p,null,8554));
        assertFalse(CameraStreamPolicy.allows(null,"192.168.1.9",8554));
        assertNull(CameraStreamPolicy.playbackUri(null));
        for(String user:new String[]{"viewer","view@er","юзер","space user","%?/#","a+b"})
            for(String pass:new String[]{"","p:a@ss /?","пароль","%?/#","a+b"}){
                URI u=URI.create(CameraStreamPolicy.playbackUri(camera(user,pass)));
                assertEquals(user+":"+pass,u.getUserInfo());assertEquals("192.168.1.9",u.getHost());
                assertEquals(8554,u.getPort());assertEquals("/sub",u.getRawPath());
                assertEquals("channel=1",u.getRawQuery());
            }
    }
}
