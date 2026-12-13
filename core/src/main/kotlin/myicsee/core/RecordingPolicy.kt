package myicsee.core

/** Strict observed recording modes, time sections, and bounded local patrol selection. */
object RecordingPolicy {
    private val modes=listOf("ConfigRecord","ManualRecord","ClosedRecord")
    @JvmStatic fun mode(raw:Any?):Int? = modes.indexOf(raw).takeIf{it>=0}
    @JvmStatic fun wireMode(value:Int):String? = modes.getOrNull(value)
    data class Section(val enabled:Boolean,val start:Int,val end:Int)
    private val pattern=Regex("([01]) ([0-9]{2}):([0-9]{2}):([0-9]{2})-([0-9]{2}):([0-9]{2}):([0-9]{2})")
    @JvmStatic fun section(raw:Any?):Section? {
        if(raw !is String)return null
        val m=pattern.matchEntire(raw)?:return null
        val n=m.groupValues.drop(1).map{it.toInt()}
        fun seconds(h:Int,m:Int,s:Int,end:Boolean):Int? {
            if(end&&h==24&&m==0&&s==0)return 86400
            if(h !in 0..23||m !in 0..59||s !in 0..59)return null
            return h*3600+m*60+s
        }
        val a=seconds(n[1],n[2],n[3],false)?:return null
        val b=seconds(n[4],n[5],n[6],true)?:return null
        val enabled=n[0]==1
        if(b<a||enabled&&b==a)return null
        return Section(enabled,a,b)
    }
    @JvmStatic fun validPatrol(indices:IntArray,count:Int):Boolean = count in 2..32 && indices.size in 2..4 && indices.all{it in 0 until count} && indices.distinct().size==indices.size
}
