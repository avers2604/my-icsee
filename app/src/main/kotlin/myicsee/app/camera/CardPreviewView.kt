package myicsee.app.camera

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import myicsee.core.PreviewDelivery
import myicsee.core.PreviewMode
import myicsee.core.PreviewNetworkGuard
import myicsee.core.SnapshotPolicy
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.widget.FrameLayout
import myicsee.core.CardPreviewPolicy
import myicsee.core.PlaybackAdmission
import myicsee.core.PlaybackKind

/** One explicit, silent RTSP still capture. Owns the sole card decoder on the main thread. */
internal class CardPreviewView(
    private val host:Activity,
    private val cameraId:String,
    private val lens:Int,
    private val mode:PreviewMode,
    result:(Bitmap?)->Unit
):FrameLayout(host){
    private val handler=Handler(Looper.getMainLooper())
    private val texture=TextureView(host)
    private val delivery=PreviewDelivery(result,Bitmap::recycle)
    private var player:CameraPlayer?=null
    @Volatile private var finished=false
    @Volatile private var snapshotClient:OnvifMediaClient?=null
    private var lease:PlaybackAdmission.Lease?=null
    private var registered=false
    private var started=false
    private var rendered=false
    private var dimensions:Pair<Int,Int>?=null
    private var selectedProfile:CameraProfile?=null
    private var networkGuard:PreviewNetworkGuard?=null
    private var jpegWorkerRunning=false
    private val networkCheck=object:Runnable {
        override fun run(){
            if(finished)return
            val profile=selectedProfile
            if(profile==null||networkGuard?.check(CameraReachability.network(host,profile))!=true){finish(null);return}
            handler.postDelayed(this,500L)
        }
    }
    private val timeout=Runnable{if(mode==PreviewMode.LIVE&&rendered)captureFrame()else finish(null)}
    private val capture=Runnable{captureFrame()}
    private val startTask=Runnable{if(!finished&&isAttachedToWindow)startCapture()else finish(null)}
    private val deliverTask=Runnable{
        if(!isAttachedToWindow||host.isFinishing||host.isDestroyed)delivery.invalidate()
        delivery.deliver()
    }
    private fun captureFrame(){
        if(!finished){
            val profile=selectedProfile
            val size=dimensions
            val valid=profile!=null&&networkGuard?.check(CameraReachability.network(host,profile))==true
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
        override fun onActivityPaused(activity:Activity){if(activity===host)cancelPreview()}
        override fun onActivityStopped(activity:Activity){if(activity===host)cancelPreview()}
        override fun onActivitySaveInstanceState(activity:Activity,state:Bundle){}
        override fun onActivityDestroyed(activity:Activity){if(activity===host)cancelPreview()}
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
        lease=PlaybackAdmission.shared.tryAcquire(PlaybackKind.CARD)
        if(lease==null){finish(null);return}
        host.registerActivityLifecycleCallbacks(lifecycle);registered=true
        handler.postDelayed(timeout,mode.deadlineMs)
        if(!handler.post(startTask))finish(null)
    }
    private fun startCapture(){
        try{
            if(host.isFinishing||host.isDestroyed)throw IllegalStateException()
            val owner=CameraVault(host).read(cameraId)?:throw IllegalStateException()
            require(CardPreviewPolicy.validLens(lens,owner.hasSecondLens()))
            val profile=if(lens==0)owner else owner.secondLens()?:throw IllegalStateException()
            val network=CameraReachability.network(host,profile)?:throw IllegalStateException()
            CameraStreamPolicy.playbackUri(profile)?:throw IllegalStateException()
            selectedProfile=profile
            val guard=PreviewNetworkGuard(network);networkGuard=guard
            handler.post(networkCheck)
            if(mode==PreviewMode.JPEG){startJpeg(profile,network,guard);return}
            val current=Media3CameraPlayer(host,network,profile,texture)
            player=current
            current.start(object:CameraPlayer.Listener{
                override fun onSize(width:Int,height:Int){
                    if(!finished&&player===current)dimensions=CardPreviewPolicy.size(width,height)
                }
                override fun onFirstFrame(){
                    if(finished||player!==current)return
                    rendered=true
                    handler.removeCallbacks(capture)
                    if(mode==PreviewMode.STILL)handler.postDelayed(capture,150)
                }
                override fun onFailure(){finish(null)}
                override fun onEnded(){finish(null)}
            })
        }catch(e:Exception){finish(null)}
    }
    private fun startJpeg(profile:CameraProfile,network:android.net.Network,guard:PreviewNetworkGuard){
        if(!profile.hasOnvif()){finish(null);return}
        jpegWorkerRunning=true
        val worker=Thread({
            var bitmap:Bitmap?=null
            try{
                if(finished||!guard.check(CameraReachability.network(host,profile)))return@Thread
                val current=OnvifMediaClient(host,OnvifDiscovery.Result(profile.host(),profile.deviceService),profile.user,profile.password,network)
                snapshotClient=current
                current.use{
                    if(finished||!guard.check(CameraReachability.network(host,profile)))return@Thread
                    val bytes=current.snapshotJpeg(profile.profileToken)
                    if(finished||!guard.check(CameraReachability.network(host,profile)))return@Thread
                    val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
                    require(SnapshotPolicy.dimensions(bounds.outWidth,bounds.outHeight))
                    val target=checkNotNull(CardPreviewPolicy.size(bounds.outWidth,bounds.outHeight))
                    var sample=1
                    while(maxOf(bounds.outWidth,bounds.outHeight)/sample>960)sample*=2
                    val decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.ARGB_8888})
                    if(decoded!=null){
                        try{bitmap=Bitmap.createScaledBitmap(decoded,target.first,target.second,true)}
                        finally{if(bitmap!==decoded)decoded.recycle()}
                    }
                }
            }catch(e:Exception){bitmap?.recycle();bitmap=null}
            finally{
                snapshotClient=null;val delivered=bitmap
                handler.post{
                    jpegWorkerRunning=false
                    if(finished){delivered?.recycle();releaseLease()}
                    else if(!guard.check(CameraReachability.network(host,profile))){
                        delivered?.recycle();finish(null)
                    }else finish(delivered)
                }
            }
        },"MyICSee-jpeg-preview")
        try{worker.start()}catch(e:Exception){jpegWorkerRunning=false;throw e}
    }
    private fun finish(bitmap:Bitmap?){
        if(finished){bitmap?.recycle();return}
        finished=true
        networkGuard?.cancel();networkGuard=null
        handler.removeCallbacks(networkCheck)
        val snapshot=snapshotClient;snapshotClient=null
        runCatching{snapshot?.close()}
        handler.removeCallbacks(timeout);handler.removeCallbacks(capture);handler.removeCallbacks(startTask)
        if(registered){registered=false;runCatching{host.unregisterActivityLifecycleCallbacks(lifecycle)}}
        val old=player;player=null
        runCatching{old?.close()}
        selectedProfile=null;dimensions=null
        if(!jpegWorkerRunning)releaseLease()
        if(delivery.complete(bitmap)&&!handler.post(deliverTask))delivery.abandon()
    }
    private fun releaseLease(){lease?.close();lease=null}
    private fun cancelPreview(){delivery.invalidate();finish(null)}
    override fun onDetachedFromWindow(){cancelPreview();super.onDetachedFromWindow()}
}
