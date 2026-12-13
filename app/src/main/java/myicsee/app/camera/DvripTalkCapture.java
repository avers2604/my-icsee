package myicsee.app.camera;

import android.media.*;
import android.os.SystemClock;
import java.io.IOException;

/** Microphone starts only after successful claim, and never saves recorded samples. */
final class DvripTalkCapture implements AutoCloseable {
    private AudioRecord record;
    private volatile boolean closed;
    synchronized void start()throws IOException{
        if(closed||record!=null)throw new IOException("Microphone unavailable");
        int minimum=AudioRecord.getMinBufferSize(8000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
        if(minimum<=0||minimum>262144)throw new IOException("Unsupported microphone format");
        AudioRecord next=new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,8000,
            AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(minimum,2560));
        try{
            if(next.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Microphone initialization");
            next.startRecording();
            if(next.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Microphone start");
            record=next;
        }catch(Exception e){next.release();throw new IOException("Microphone unavailable",e);}
    }
    short[] nextBlock(long deadline)throws Exception{
        short[] pcm=new short[320];int count=0;
        while(count<pcm.length&&!closed&&SystemClock.elapsedRealtime()<deadline){
            int n;
            synchronized(this){
                if(closed||record==null)return null;
                n=record.read(pcm,count,pcm.length-count,AudioRecord.READ_NON_BLOCKING);
            }
            if(n<0)throw new IOException("Microphone read failed");
            count+=n;if(n==0)Thread.sleep(5);
        }
        return count==pcm.length&&!closed?pcm:null;
    }
    @Override public synchronized void close(){
        closed=true;
        if(record!=null){
            try{record.stop();}catch(RuntimeException ignored){}
            record.release();record=null;
        }
    }
}
