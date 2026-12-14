package myicsee.app.camera;

import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;

/** Offline tests of the production WS-Discovery XML codec. */
public class OnvifXmlMutationTest {
    private static final String ID = "urn:uuid:12345678-1234-1234-1234-123456789abc";
    private static final String HOST = "192.168.1.9";
    private static final String GOOD = "http://" + HOST + ":8080/onvif/device_service";

    private static void verify(boolean condition) {
        if (!condition) throw new AssertionError("ONVIF XML invariant failed");
    }

    private static byte[] response(String addresses) {
        return ("<s:Envelope xmlns:s=\"" + OnvifDiscoveryCodec.SOAP + "\" xmlns:a=\"" + OnvifDiscoveryCodec.ADDR +
                "\" xmlns:d=\"" + OnvifDiscoveryCodec.DISC + "\"><s:Header><a:RelatesTo>" + ID +
                "</a:RelatesTo><a:Action>" + OnvifDiscoveryCodec.DISC + "/ProbeMatches</a:Action></s:Header>" +
                "<s:Body><d:ProbeMatches><d:ProbeMatch><d:XAddrs>" + addresses +
                "</d:XAddrs></d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }

    private static List<String> parse(byte[] raw) throws Exception {
        return OnvifDiscoveryCodec.parse(raw, raw.length, ID, InetAddress.getByAddress(new byte[]{(byte)192,(byte)168,1,9}));
    }

    @Test public void normalizedEndpointPaths() throws Exception {
        verify(parse(response(GOOD)).equals(List.of(GOOD)));
        for (String path : List.of("/a/../onvif", "/./onvif", "//onvif", "/a//onvif", "/%2e%2e/onvif", "/%2Fonvif", "/../onvif")) {
            verify(parse(response("http://" + HOST + path)).isEmpty());
        }
    }

    @Test public void boundedXmlMutations() throws Exception {
        byte[] seed = response(GOOD + " http://192.168.1.10/onvif " + GOOD);
        verify(parse(seed).equals(List.of(GOOD)));
        Random random = new Random(1210);
        for (int i = 0; i < 2000; i++) {
            byte[] raw;
            switch (random.nextInt(4)) {
                case 0: raw = Arrays.copyOf(seed, random.nextInt(seed.length + 1)); break;
                case 1: raw = seed.clone(); for (int j = 0; j < 4; j++) raw[random.nextInt(raw.length)] = (byte)random.nextInt(256); break;
                case 2: raw = Arrays.copyOf(seed, seed.length + random.nextInt(64)); break;
                default: raw = new byte[random.nextInt(256)]; random.nextBytes(raw);
            }
            byte[] before = raw.clone();
            List<String> accepted = parse(raw);
            verify(Arrays.equals(raw, before) && accepted.size() <= 8 && accepted.stream().distinct().count() == accepted.size());
            for (String endpoint : accepted) {
                URI uri = URI.create(endpoint);
                verify(HOST.equals(uri.getHost()) && List.of("http", "https").contains(uri.getScheme()));
                verify(uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null);
                verify(uri.getRawPath().equals(uri.normalize().getRawPath()) && !uri.getRawPath().startsWith("//") && !uri.getRawPath().contains("%"));
            }
        }
        verify(parse(new byte[OnvifDiscoveryCodec.MAX_PACKET + 1]).isEmpty());
        byte[] malformed = ("<!DOCTYPE x>" + new String(seed, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
        verify(parse(malformed).isEmpty());
    }

    public static void main(String[] args) throws Exception {
        OnvifXmlMutationTest test = new OnvifXmlMutationTest();
        test.normalizedEndpointPaths();
        test.boundedXmlMutations();
        System.out.println("ONVIF XML: path regression and 2000 mutation inputs passed");
    }
}
