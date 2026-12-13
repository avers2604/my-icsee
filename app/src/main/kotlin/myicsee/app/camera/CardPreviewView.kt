package myicsee.app.camera

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import myicsee.core.CardPreviewPolicy

/** One explicit, silent RTSP still capture. Owns the sole card decoder on the main thread. */
@OptIn(markerClass = [UnstableApi::class])
internal class CardPreviewView(
    private val host:Activity,
    private val cameraId:String,
    private val lens:Int,
    private val result:(Bitmap?)->Unit
):FrameLayout(host){
    private val handler=Handler(Looper.getMainLooper())
    private val texture=TextureView(host)
    private var player:ExoPlayer?=null
    private var finished=false
    private var ownsLease=false
    private var registered=false
    private var started=false
    private var rendered=false
    private var dimensions:Pair<Int,Int>?=null
    private var selectedProfile:CameraProfile?=null
    private var selectedNetwork:android.net.Network?=null
    private val timeout=Runnable{finish(null)}
    private val capture=Runnable{
        if(!finished){
            val profile=selectedProfile
            val size=dimensions
            val valid=profile!=null&&selectedNetwork!=null&&selectedNetwork==CameraReachability.network(host,profile)
            val bitmap=if(valid&&rendered&&texture.isAvailable&&size!=null)
                runCatching{texture.getBitmap(size.first,size.second)}.getOrNull()
            else null
            finish(bitmap)
        }
    }
    private val lifecycle=object:Application.ActivityLifecycleCallbacks{
        override fun onActivityCreated(activity:Activity,state:Bundle?){}
        override fun onActivityStarted(activity:Activity){}
        override fun onActivityResumed(activity:Activity){}
        override fun onActivityPaused(activity:Activity){if(activity===host)finish(null)}
        override fun onActivityStopped(activity:Activity){if(activity===host)finish(null)}
        override fun onActivitySaveInstanceState(activity:Activity,state:Bundle){}
        override fun onActivityDestroyed(activity:Activity){if(activity===host)finish(null)}
    }
    init{
        setBackgroundColor(android.graphics.Color.BLACK)
        addView(texture,LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT))
    }
    override fun onAttachedToWindow(){
        super.onAttachedToWindow()
        if(started||finished)return
        started=true
        // All view lifecycle calls are on the main thread. Refuse overlap even during Compose detach/recompose.
        if(owner!=null){finish(null);return}
        owner=this;ownsLease=true
        host.registerActivityLifecycleCallbacks(lifecycle);registered=true
        handler.postDelayed(timeout,CardPreviewPolicy.TIMEOUT_MS)
        handler.post{if(!finished&&isAttachedToWindow)startCapture()else finish(null)}
    }
    private fun startCapture(){
        try{
            if(host.isFinishing||host.isDestroyed)throw IllegalStateException()
            val owner=CameraVault(host).read(cameraId)?:throw IllegalStateException()
            require(CardPreviewPolicy.validLens(lens,owner.hasSecondLens()))
            val profile=if(lens==0)owner else owner.secondLens()?:throw IllegalStateException()
            val network=CameraReachability.network(host,profile)?:throw IllegalStateException()
            val uri=CameraStreamPolicy.playbackUri(profile)?:throw IllegalStateException()
            selectedProfile=profile;selectedNetwork=network
            val current=ExoPlayer.Builder(host)
                .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(1000,5000,500,1000).build())
                .build()
            player=current
            current.setVideoTextureView(texture)
            current.volume=0f
            current.trackSelectionParameters=current.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO,true).setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
            current.addListener(object:Player.Listener{
                override fun onVideoSizeChanged(videoSize:VideoSize){
                    dimensions=CardPreviewPolicy.size(videoSize.width,videoSize.height)
                }
                override fun onRenderedFirstFrame(){
                    if(finished||player!==current)return
                    rendered=true
                    handler.removeCallbacks(capture)
                    // Allow TextureView to present the frame before reading its small bitmap.
                    handler.postDelayed(capture,150)
                }
                override fun onPlayerError(error:PlaybackException){finish(null)}
                override fun onPlaybackStateChanged(state:Int){if(state==Player.STATE_ENDED)finish(null)}
            })
            current.setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true)
                .setTimeoutMs(8000).setDebugLoggingEnabled(false)
                .setSocketFactory(CameraSocketFactory(host,network,profile))
                .createMediaSource(MediaItem.fromUri(uri)))
            current.prepare();current.play()
        }catch(e:Exception){finish(null)}
    }
    private fun finish(bitmap:Bitmap?){
        if(finished){bitmap?.recycle();return}
        finished=true
        handler.removeCallbacks(timeout);handler.removeCallbacks(capture)
        if(registered){host.unregisterActivityLifecycleCallbacks(lifecycle);registered=false}
        val old=player;player=null
        if(old!=null){
            runCatching{old.clearVideoTextureView(texture)}
            runCatching{old.release()}
        }
        selectedProfile=null;selectedNetwork=null
        if(ownsLease&&owner===this){owner=null;ownsLease=false}
        handler.post{result(bitmap)}
    }
    override fun onDetachedFromWindow(){finish(null);super.onDetachedFromWindow()}
    companion object { private var owner:CardPreviewView?=null }
}
