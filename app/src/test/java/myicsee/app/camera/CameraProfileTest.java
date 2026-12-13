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
    @Test public void kotlinProfilePreservesPublicFieldsAndRedactsSecrets(){
        String id=CameraProfile.newId(), endpoint="rtsp://192.168.1.9:8554/sub?channel=1";
        CameraProfile p=CameraProfile.of(id,"  Camera  ",endpoint,"viewer","sensitive-secret");
        assertNotNull(p);assertEquals(id,p.id);assertEquals("Camera",p.name);
        assertEquals(endpoint,p.endpoint);assertEquals(8554,p.port());
        assertEquals("CameraProfile(redacted)",p.toString());
        assertNull(CameraProfile.of(null,"Camera",endpoint,"",""));
        assertNull(CameraProfile.of(id,null,endpoint,"",""));
        assertNull(CameraProfile.of(id,"Camera",null,"",""));
        assertNull(CameraProfile.of(id,"Camera",endpoint,null,""));
        assertNull(CameraProfile.of(id,"Camera",endpoint,"",null));
        assertNotNull(CameraProfile.of(id,"\u00a0",endpoint,"",""));
        assertFalse(CameraProfile.validEndpoint(null));
        assertFalse(CameraProfile.validEndpoint("rtsp://192.168.1.2:0554/live"));
    }
    @Test public void secondLensKeepsIdentityWithoutLeakingOrGuessing(){
        CameraProfile p=CameraProfile.of(CameraProfile.newId(),"Camera","rtsp://192.168.1.9/sub","viewer","secret");
        CameraProfile primary=p.withOnvif("http://192.168.1.9/onvif/device_service","main");
        assertNotNull(primary);assertTrue(primary.hasOnvif());assertNull(primary.secondLens());
        assertNull(primary.withSecondLens(null,"b","rtsp://192.168.1.9/second","sub"));
        assertNull(primary.withSecondLens("a","a","rtsp://192.168.1.9/second","sub"));
        assertNull(primary.withSecondLens("a","b","rtsp://192.168.1.10/second","sub"));
        assertNull(primary.withSecondLens("a","b",p.endpoint,"sub"));
        CameraProfile dual=primary.withSecondLens("a","b","rtsp://192.168.1.9/second","sub");
        assertNotNull(dual);assertTrue(dual.hasSecondLens());
        CameraProfile sub=dual.secondLens();assertNotNull(sub);
        assertEquals(p.id,sub.id);assertEquals("sub",sub.profileToken);
        assertEquals(p.password,sub.password);assertFalse(sub.hasSecondLens());
        assertEquals("CameraProfile(redacted)",sub.toString());
    }
}
