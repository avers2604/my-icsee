package myicsee.app.camera;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.Test;
import org.xml.sax.SAXException;
import static org.junit.Assert.*;

/** Offline production SOAP decoder checks. No request sending or camera credentials. */
public class OnvifMediaMutationTest {
    private static final String HOST = "192.168.1.9";
    private static final String ENDPOINT = "http://" + HOST + "/onvif/media";
    private static byte[] soap(String body) {
        return ("<s:Envelope xmlns:s=\"" + OnvifMediaCodec.SOAP + "\" xmlns:tds=\"" + OnvifMediaCodec.DEVICE
                + "\" xmlns:trt=\"" + OnvifMediaCodec.MEDIA + "\" xmlns:tt=\"" + OnvifMediaCodec.TT
                + "\" xmlns:tptz=\"" + OnvifMediaCodec.PTZ + "\"><s:Body>" + body + "</s:Body></s:Envelope>")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] capabilities(String endpoint) {
        return soap("<tds:GetCapabilitiesResponse><tds:Capabilities><tt:Media><tt:XAddr>" + endpoint
                + "</tt:XAddr></tt:Media><tt:PTZ><tt:XAddr>" + endpoint
                + "</tt:XAddr></tt:PTZ></tds:Capabilities></tds:GetCapabilitiesResponse>");
    }

    private static byte[] profiles() {
        String main = "<trt:Profiles token=\"main\"><tt:Name>Main</tt:Name><tt:VideoEncoderConfiguration>"
                + "<tt:Encoding>H264</tt:Encoding><tt:Resolution><tt:Width>1920</tt:Width>"
                + "<tt:Height>1080</tt:Height></tt:Resolution></tt:VideoEncoderConfiguration></trt:Profiles>";
        String sub = main.replace("main", "sub").replace("Main", "Sub").replace("1920", "640").replace("1080", "360");
        return soap("<trt:GetProfilesResponse>" + main + sub + "</trt:GetProfilesResponse>");
    }

    @Test public void capabilitiesRequireCanonicalNumericPeer() throws Exception {
        byte[] response = capabilities(ENDPOINT);
        assertEquals(ENDPOINT, OnvifMediaCodec.mediaEndpoint(response, HOST));
        assertEquals(ENDPOINT, OnvifMediaCodec.ptzEndpoint(response, HOST));
        for (String invalid : new String[]{"192.168.265", "192.168.001.9", "3232235785", "camera.local", null, "192.168.1.10"}) {
            try {
                OnvifMediaCodec.mediaEndpoint(response, invalid);
                fail("Noncanonical or foreign peer accepted");
            } catch (IOException expected) {}
            try {
                OnvifMediaCodec.ptzEndpoint(response, invalid);
                fail("Noncanonical or foreign peer accepted");
            } catch (IOException expected) {}
        }
    }

    private static byte[] mutate(Random random, byte[] seed) {
        byte[] raw;
        switch (random.nextInt(4)) {
            case 0: return Arrays.copyOf(seed, random.nextInt(seed.length + 1));
            case 1:
                raw = seed.clone();
                for (int j=0; j<4; j++) raw[random.nextInt(raw.length)] = (byte)random.nextInt(256);
                return raw;
            case 2: return Arrays.copyOf(seed, seed.length + random.nextInt(64));
            default: raw = new byte[random.nextInt(256)]; random.nextBytes(raw); return raw;
        }
    }

    @Test public void boundedProfileAndCapabilitiesMutations() throws Exception {
        byte[] profiles = profiles(), caps = capabilities(ENDPOINT);
        assertEquals("sub", OnvifMediaCodec.profiles(profiles).get(0).token);
        Random random = new Random(1212);
        for (int i=0; i<1000; i++) {
            byte[] raw = mutate(random, profiles), copy = raw.clone();
            try {
                List<OnvifMediaCodec.Profile> decoded = OnvifMediaCodec.profiles(raw);
                assertTrue(decoded.size() <= 16);
                Set<String> tokens = new HashSet<>();
                for (OnvifMediaCodec.Profile profile : decoded) {
                    assertTrue(OnvifMediaCodec.token(profile.token) && tokens.add(profile.token));
                    assertTrue(profile.width >= 0 && profile.width <= 8192);
                    assertTrue(profile.height >= 0 && profile.height <= 8192);
                    assertTrue(List.of("H264","H265","JPEG","MPEG4","?").contains(profile.encoding));
                }
            } catch (IOException | SAXException rejected) {}
            assertArrayEquals(copy, raw);
            raw = mutate(random, caps); copy = raw.clone();
            try {
                URI endpoint = URI.create(OnvifMediaCodec.mediaEndpoint(raw, HOST));
                assertEquals(HOST, endpoint.getHost());
                assertTrue(List.of("http","https").contains(endpoint.getScheme()));
                assertNull(endpoint.getRawUserInfo());
                assertNull(endpoint.getRawQuery());
                assertNull(endpoint.getRawFragment());
                assertEquals(endpoint.normalize().getRawPath(), endpoint.getRawPath());
                assertFalse(endpoint.getRawPath().contains("%"));
            } catch (IOException | SAXException rejected) {}
            assertArrayEquals(copy, raw);
        }
    }

    @Test public void rejectsWrongSoapAndOversizedXml() throws Exception {
        String valid = new String(profiles(), StandardCharsets.UTF_8);
        for (byte[] invalid : List.of(
                new byte[OnvifMediaCodec.MAX_XML+1],
                ("<!DOCTYPE x>" + valid).getBytes(StandardCharsets.UTF_8),
                valid.replace("</s:Body>", "</s:Body><s:Body/>").getBytes(StandardCharsets.UTF_8),
                valid.replace("GetProfilesResponse", "GetStreamUriResponse").getBytes(StandardCharsets.UTF_8),
                soap("<trt:GetProfilesResponse>" + "<tt:X>".repeat(25) + "</tt:X>".repeat(25) + "</trt:GetProfilesResponse>"))) {
            try { OnvifMediaCodec.profiles(invalid); fail("Invalid SOAP response accepted"); }
            catch (IOException | SAXException expected) {}
        }
    }
}
