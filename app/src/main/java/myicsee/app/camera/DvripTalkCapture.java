package myicsee.app.camera;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.*;
import android.os.SystemClock;
import java.io.IOException;
import java.util.Arrays;

/** Microphone starts only after successful claim and a current permission check. */
final class DvripTalkCapture implements AutoCloseable {
    private final Context context;
    private AudioRecord record;
    private volatile boolean closed;
    DvripTalkCapture(Context context){this.context=context.getApplicationContext();}
    synchronized void start()throws IOException{
        if(closed||record!=null)throw new IOException("Microphone unavailable");
        int minimum=AudioRecord.getMinBufferSize(8000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
        if(minimum<=0||minimum>262144)throw new IOException("Unsupported microphone format");
        if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            throw new IOException("Microphone permission unavailable");
        AudioRecord next=null;
        try{
            next=new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,8000,
                AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(minimum,2560));
            if(next.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Microphone initialization");
            next.startRecording();
            if(next.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Microphone start");
            record=next;
        }catch(Exception e){if(next!=null)try{next.release();}catch(RuntimeException ignored){}throw new IOException("Microphone unavailable",e);}
    }
    short[] nextBlock(long deadline)throws Exception{
        short[] pcm=new short[320];int count=0;boolean delivered=false;
        try{
            if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
                throw new IOException("Microphone permission unavailable");
            while(count<pcm.length&&!closed&&SystemClock.elapsedRealtime()<deadline){
                int n;
                synchronized(this){
                    if(closed||record==null)return null;
                    n=record.read(pcm,count,pcm.length-count,AudioRecord.READ_NON_BLOCKING);
                }
                if(n<0||n>pcm.length-count)throw new IOException("Microphone read failed");
                count+=n;if(n==0)Thread.sleep(5);
            }
            delivered=count==pcm.length&&!closed;
            return delivered?pcm:null;
        }finally{if(!delivered)Arrays.fill(pcm,(short)0);}
    }
    @Override public synchronized void close(){
        closed=true;
        if(record!=null){
            try{record.stop();}catch(RuntimeException ignored){}
            try{record.release();}catch(RuntimeException ignored){}finally{record=null;}
        }
    }
}
