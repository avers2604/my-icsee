package myicsee.app.camera;

import android.app.Activity;
import android.content.Context;
import android.os.Looper;
import myicsee.core.DetectionOverlayTransform;
import android.view.*;
import android.widget.FrameLayout;

/** Surface fits the reported display aspect without stretching; no bitmap copies. */
final class CameraVideoFrame extends FrameLayout {
    final SurfaceView surface;
    private double aspect=16.0/9;
    private boolean videoSizeKnown;
    private LocalPersonOverlay analysisOverlay;
    private int analysisRotation;
    private boolean analysisMirror;
    private myicsee.core.PixelBounds lastBounds;
    private int overlayWidth,overlayHeight;
    private Runnable analysisRetired;
    CameraVideoFrame(Context context){
        super(context);setBackgroundColor(0xff000000);
        surface=new SurfaceView(context);
        if(context instanceof Activity activity &&
            (activity.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)!=0)
            surface.setSecure(true);
        addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
    }
    void videoSize(int width,int height,float pixelRatio){
        if(width>0&&height>0&&Float.isFinite(pixelRatio)&&pixelRatio>0){
            double next=(double)width*pixelRatio/height;
            if(next>=0.1&&next<=10){
                videoSizeKnown=true;
                if(Math.abs(next-aspect)>0.001){aspect=next;requestLayout();}
                return;
            }
        }
        videoSizeKnown=false;
        clearAnalysisOverlay();
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        super.onMeasure(widthSpec,heightSpec);
        int[] fit=CameraGridPolicy.fit(getMeasuredWidth(),getMeasuredHeight(),aspect);
        surface.measure(View.MeasureSpec.makeMeasureSpec(fit[0],View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(fit[1],View.MeasureSpec.EXACTLY));
    }

    /** Opt-in attachment point only. Caller owns the approved analysis session and verified
     * source orientation; no inference is started here. Requires a secure Activity window.
     * An orientation/source change must detach and use a new epoch.
     */
    boolean attachAnalysisOverlay(LocalPersonOverlay overlay,long epoch,int rotation,boolean mirror,Runnable onRetired){
        requireMain();
        if(!(getContext() instanceof Activity activity)
            ||(activity.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)==0
            ||!videoSizeKnown||overlay==null||overlay.getParent()!=null||epoch<=0||onRetired==null
            ||(rotation!=0&&rotation!=90&&rotation!=180&&rotation!=270))return false;
        overlay.start(epoch);
        clearAnalysisOverlay();
        analysisOverlay=overlay;analysisRotation=rotation;analysisMirror=mirror;lastBounds=null;
        analysisRetired=onRetired;
        try{addView(overlay,new FrameLayout.LayoutParams(-1,-1,Gravity.TOP|Gravity.START));}
        catch(RuntimeException failure){clearAnalysisOverlay();throw failure;}
        requestLayout();
        return true;
    }

    /** Retire display and notify its session owner exactly once, without joining the worker. */
    void clearAnalysisOverlay(){
        requireMain();
        LocalPersonOverlay old=analysisOverlay;
        Runnable retired=analysisRetired;
        analysisOverlay=null;analysisRetired=null;lastBounds=null;
        if(old!=null){
            try{old.stop();removeView(old);}
            finally{if(retired!=null)retired.run();}
        }
    }

    /** A retired controller cannot detach another controller's overlay. */
    void clearAnalysisOverlay(LocalPersonOverlay expected){
        requireMain();
        if(analysisOverlay==expected)clearAnalysisOverlay();
    }

    void resetAnalysisVideo(){
        requireMain();
        videoSizeKnown=false;
        clearAnalysisOverlay();
    }

    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        super.onLayout(changed,left,top,right,bottom);
        LocalPersonOverlay overlay=analysisOverlay;
        if(overlay==null)return;
        // Both children share this FrameLayout's coordinate space. Do not infer the
        // displayed rectangle from coded frame size or the nominal 16:9 default.
        int width=overlay.getWidth(),height=overlay.getHeight();
        int x0=surface.getLeft()-overlay.getLeft(),y0=surface.getTop()-overlay.getTop();
        int x1=surface.getRight()-overlay.getLeft(),y1=surface.getBottom()-overlay.getTop();
        if(lastBounds!=null && width==overlayWidth && height==overlayHeight
            && x0==lastBounds.getLeft() && y0==lastBounds.getTop()
            && x1==lastBounds.getRight() && y1==lastBounds.getBottom())return;
        overlayWidth=width;overlayHeight=height;
        updateGeometry(x0,y0,x1,y1);
    }

    private void updateGeometry(int x0,int y0,int x1,int y1){
        lastBounds=new myicsee.core.PixelBounds(x0,y0,x1,y1);
        analysisOverlay.geometry(DetectionOverlayTransform.fromMeasuredBounds(
            overlayWidth,overlayHeight,lastBounds,analysisRotation,analysisMirror));
    }

    @Override protected void onDetachedFromWindow(){
        clearAnalysisOverlay();
        super.onDetachedFromWindow();
    }

    private static void requireMain(){
        if(Looper.myLooper()!=Looper.getMainLooper())throw new IllegalStateException("Preview UI owner required");
    }
}
