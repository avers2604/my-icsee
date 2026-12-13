package myicsee.app.camera;

/** Pure paging model; only the selected cell may own a decoder. */
final class CameraGridPolicy {
    private CameraGridPolicy(){}
    static boolean validMode(int mode){return mode==1||mode==2||mode==4;}
    static int pageStart(int count,int selected,int mode){
        if(!validMode(mode)||count<1||count>CameraProfile.LIMIT||selected<0||selected>=count)return -1;
        return selected/mode*mode;
    }
    static int pageTarget(int count,int selected,int mode,int delta){
        int start=pageStart(count,selected,mode);
        if(start<0||(delta!=1&&delta!=-1))return -1;
        int target=start+delta*mode;return target>=0&&target<count?target:-1;
    }
    static int cell(int count,int selected,int mode,int slot){
        int start=pageStart(count,selected,mode);
        if(start<0||slot<0||slot>=mode)return -1;
        int index=start+slot;return index<count?index:-1;
    }
    static int[] fit(int width,int height,double aspect){
        if(width<=0||height<=0)return new int[]{0,0};
        if(!Double.isFinite(aspect)||aspect<=0)return new int[]{width,height};
        if(width/(double)height>aspect)return new int[]{Math.max(1,(int)Math.round(height*aspect)),height};
        return new int[]{width,Math.max(1,(int)Math.round(width/aspect))};
    }
}
