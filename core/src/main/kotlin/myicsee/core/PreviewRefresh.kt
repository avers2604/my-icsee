package myicsee.core

/** Opt-in, single visible target. No refresh during a request, modal operation or background. */
object PreviewRefresh {
    fun interval(seconds:Int):Int = if(seconds in setOf(30,60,120)) seconds else 60
    fun delayMillis(seconds:Int):Long = interval(seconds)*1000L
    fun canRefresh(allowed:Boolean,cameraTab:Boolean,visible:Boolean,busy:Boolean,requestActive:Boolean):Boolean =
        allowed && cameraTab && visible && !busy && !requestActive
}
