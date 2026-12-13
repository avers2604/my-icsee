package myicsee.app.camera;

import android.content.Context;
import android.view.*;
import android.widget.FrameLayout;

/** Surface fits the reported display aspect without stretching; no bitmap copies. */
final class CameraVideoFrame extends FrameLayout {
    final SurfaceView surface;
    private double aspect=16.0/9;
    CameraVideoFrame(Context context){
        super(context);setBackgroundColor(0xff000000);
        surface=new SurfaceView(context);surface.setSecure(true);
        addView(surface,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
    }
    void videoSize(int width,int height,float pixelRatio){
        if(width>0&&height>0&&Float.isFinite(pixelRatio)&&pixelRatio>0){
            double next=(double)width*pixelRatio/height;
            if(next>=0.1&&next<=10&&Math.abs(next-aspect)>0.001){aspect=next;requestLayout();}
        }
    }
    @Override protected void onMeasure(int widthSpec,int heightSpec){
        super.onMeasure(widthSpec,heightSpec);
        int[] fit=CameraGridPolicy.fit(getMeasuredWidth(),getMeasuredHeight(),aspect);
        surface.measure(View.MeasureSpec.makeMeasureSpec(fit[0],View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(fit[1],View.MeasureSpec.EXACTLY));
    }
}
