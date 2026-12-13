package myicsee.app.camera;
import org.junit.Test;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;
public class CameraPtzTest {
    private byte[] soap(String body){
        return ("<s:Envelope xmlns:s=\""+OnvifMediaCodec.SOAP+"\" xmlns:p=\""+OnvifMediaCodec.PTZ+"\" xmlns:t=\""+OnvifMediaCodec.TT+"\"><s:Body>"+body+"</s:Body></s:Envelope>").getBytes(StandardCharsets.UTF_8);
    }
    @Test public void metadataBoundToSameHost(){
        CameraProfile p=CameraProfile.of(CameraProfile.newId(),"Camera","rtsp://192.168.1.9/sub","u","p");
        assertFalse(p.hasOnvif());
        assertTrue(p.withOnvif("http://192.168.1.9/onvif","token").hasOnvif());
        assertNull(p.withOnvif("http://192.168.1.10/onvif","token"));
        assertNull(p.withOnvif("http://192.168.1.9/onvif",""));
    }
    @Test public void finiteStepsRequireReportedGenericRange()throws Exception{
        String range="<t:Min>-0.1</t:Min><t:Max>0.1</t:Max>";
        String body="<p:GetConfigurationOptionsResponse><p:PTZConfigurationOptions><t:Spaces><t:RelativePanTiltTranslationSpace><t:URI>"+OnvifMediaCodec.GENERIC+"</t:URI><t:XRange>"+range+"</t:XRange><t:YRange>"+range+"</t:YRange></t:RelativePanTiltTranslationSpace></t:Spaces></p:PTZConfigurationOptions></p:GetConfigurationOptionsResponse>";
        assertTrue(OnvifMediaCodec.relativeSupported(soap(body),OnvifMediaCodec.Step.SMALL));
        assertTrue(OnvifMediaCodec.relativeSupported(soap(body),OnvifMediaCodec.Step.MEDIUM));
        assertFalse(OnvifMediaCodec.relativeSupported(soap(body),OnvifMediaCodec.Step.LARGE));
        assertFalse(OnvifMediaCodec.relativeSupported(soap(body.replace(OnvifMediaCodec.GENERIC,"urn:unsupported")),OnvifMediaCodec.Step.SMALL));
        String request=new String(OnvifMediaCodec.request(OnvifMediaCodec.Operation.RELATIVE,"profile","u","p",null,OnvifMediaCodec.Direction.LEFT,OnvifMediaCodec.Step.SMALL),StandardCharsets.UTF_8);
        assertTrue(request.contains("x=\"-0.05\""));assertFalse(request.contains("ContinuousMove"));
    }
    @Test public void existingPresetsAndTypedAcknowledgement()throws Exception{
        assertEquals("p1",OnvifMediaCodec.presets(soap("<p:GetPresetsResponse><p:Preset token=\"p1\"><t:Name>Door</t:Name></p:Preset></p:GetPresetsResponse>")).get(0).token);
        OnvifMediaCodec.acknowledged(soap("<p:RelativeMoveResponse/>"),OnvifMediaCodec.Operation.RELATIVE);
        try{OnvifMediaCodec.acknowledged(soap("<p:StopResponse/>"),OnvifMediaCodec.Operation.RELATIVE);fail();}catch(java.io.IOException expected){}
    }
}
