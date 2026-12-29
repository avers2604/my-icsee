package myicsee.app.camera;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static myicsee.app.camera.PersonTracking.*;
import static org.junit.Assert.*;

public class PersonTrackingTest {
    private static class Device implements Port {
        Device() throws org.json.JSONException {}
        Object human = new JSONObject().put("Enable",false).put("ShowTrack",true);
        Object track = new JSONArray().put(new JSONObject().put("Enable",0).put("ReturnTime",15));
        boolean failAck, loseRead, ignore;
        int writes;
        List<Integer> sequence = new ArrayList<>();
        public Object read(int seq,DvripSmartField field) throws Exception {
            sequence.add(seq);
            if(loseRead && writes>0)throw new IOException("lost read-back");
            return field==DvripSmartField.HUMAN ? human : track;
        }
        public boolean write(int seq, DvripSmartField field,Object raw,int before,int target) throws Exception {
            sequence.add(seq);
            writes++;
            byte[] frame = DvripLightingWire.encodeSmartWrite(1,seq,field,raw,before,target);
            assertTrue(frame.length > 20);
            if (!ignore) {
                if(field==DvripSmartField.HUMAN) human=field.patch(raw,before,target);
                else track=field.patch(raw,before,target);
            }
            return !failAck;
        }
    }

    @Test public void twoSeparateApprovalsThenStopPreservesHumanAndOtherFields() throws Exception {
        Device d=new Device();
        State initial=run(d,null,Action.READ);
        assertEquals(0,d.writes);
        assertEquals(Action.ENABLE_HUMAN,initial.next());
        assertEquals(Result.CONFLICT,run(d,initial,Action.START).result);
        assertEquals(0,d.writes);
        d.sequence.clear();
        State ready=run(d,initial,Action.ENABLE_HUMAN);
        assertEquals(List.of(1,2,3,4,5),d.sequence);
        assertEquals(Result.VERIFIED,ready.result);
        assertEquals(Action.START,ready.next());
        assertEquals(1,d.writes);
        State on=run(d,ready,Action.START);
        assertEquals(Result.VERIFIED,on.result);
        assertEquals(Action.STOP,on.next());
        d.sequence.clear();
        assertEquals(Result.VERIFIED,run(d,on,Action.STOP).result);
        assertEquals(List.of(1,2,3),d.sequence);
        assertEquals(3,d.writes);
        assertTrue(((JSONObject)d.human).getBoolean("Enable"));
        assertTrue(((JSONObject)d.human).getBoolean("ShowTrack"));
        assertEquals(15,((JSONArray)d.track).getJSONObject(0).getInt("ReturnTime"));
    }

    @Test public void unsupportedOrAmbiguousChannelCannotStart() throws Exception {
        for(Object value:new Object[]{null,new JSONObject().put("Enable",true),
            new JSONArray("[{\"Enable\":0},{\"Enable\":0}]")}) {
            Device d=new Device(); d.track=value;
            State state=run(d,null,Action.READ);
            assertEquals(Action.READ,state.next());
            assertEquals(Result.CONFLICT,run(d,state,Action.START).result);
            assertEquals(0,d.writes);
        }
    }

    @Test public void staleStatusPreventsWrite() throws Exception {
        Device d=new Device();
        State read=run(d,null,Action.READ);
        d.human=new JSONObject().put("Enable",true);
        assertEquals(Result.CONFLICT,run(d,read,Action.ENABLE_HUMAN).result);
        assertEquals(0,d.writes);
        State ready=run(d,null,Action.READ);
        d.human=null;
        assertEquals(Result.CONFLICT,run(d,ready,Action.START).result);
        assertEquals(0,d.writes);
    }

    @Test public void noReplayWhenAcknowledgmentLostOrReadBackDoesNotMatch() throws Exception {
        for(int variant=0;variant<3;variant++){
            Device d=new Device();
            d.failAck=variant==0;d.loseRead=variant==1;d.ignore=variant==2;
            State result=run(d,run(d,null,Action.READ),Action.ENABLE_HUMAN);
            assertEquals(Result.UNCERTAIN,result.result);
            assertEquals(Action.READ,result.next());
            assertEquals(Result.CONFLICT,run(d,result,Action.START).result);
            assertEquals(1,d.writes);
        }
    }

    @Test public void stopRequiresOnlyConfirmedTracking() throws Exception {
        Device d=new Device();
        d.human=null;d.track=new JSONObject().put("Enable",1);
        State running=run(d,null,Action.READ);
        assertEquals(Action.STOP,running.next());
        assertEquals(Result.VERIFIED,run(d,running,Action.STOP).result);
        assertEquals(1,d.writes);
    }

    @Test public void singleSessionTracksThreeApprovalsAndNeverReusesSequenceNumbers() throws Exception {
        Device d = new Device();
        List<Action> approvals = new ArrayList<>();
        State finalState = PersonTracking.INSTANCE.session(d, state -> {
            assertEquals(approvals.size(), d.writes);
            approvals.add(state.next());
            return state.next();
        });
        assertEquals(List.of(Action.ENABLE_HUMAN, Action.START, Action.STOP), approvals);
        assertEquals(List.of(1,2,3,4,5,6,7,8,9,10,11,12,13,14,15), d.sequence);
        assertEquals(3, d.writes);
        assertEquals(Result.VERIFIED, finalState.result);
        assertEquals(Integer.valueOf(0), finalState.tracking);
    }

    @Test public void oneSessionEndsOnRefreshConflictOrUnconfirmedWrite() throws Exception {
        Device d = new Device();
        State refreshed = PersonTracking.INSTANCE.session(d, state -> Action.READ);
        assertEquals(Result.OBSERVED, refreshed.result);
        assertEquals(List.of(1,2,3,4), d.sequence);
        State stale = PersonTracking.INSTANCE.session(d, state -> {
            d.human = null;
            return Action.ENABLE_HUMAN;
        });
        assertEquals(Result.CONFLICT, stale.result);
        assertEquals(0, d.writes);
        Device lost = new Device();
        lost.failAck = true;
        State uncertain = PersonTracking.INSTANCE.session(lost, State::next);
        assertEquals(Result.UNCERTAIN, uncertain.result);
        assertEquals(1, lost.writes);
        assertEquals(List.of(1,2,3,4,5), lost.sequence);
    }

    @Test public void laterSequencesOnlyAllowMatchingTrackingTransitions() throws Exception {
        Device d = new Device();
        assertThrows(IOException.class, () ->
            DvripLightingWire.encodeSmartWrite(1,5,DvripSmartField.MOTION,d.human,0,1));
        assertThrows(IOException.class, () ->
            DvripLightingWire.encodeSmartWrite(1,9,DvripSmartField.TRACKING,d.track,0,1));
        assertThrows(IOException.class, () ->
            DvripLightingWire.INSTANCE.trackingRead(1,15,DvripLightingWire.Section.EXTENDED));
        assertThrows(IOException.class, () ->
            DvripLightingWire.INSTANCE.trackingRead(1,16,DvripLightingWire.Section.TRACK));
    }
}
