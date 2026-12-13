package myicsee.core
import java.net.URI

enum class PreviewMode(val deadlineMs:Long,val repeatable:Boolean){
    STILL(15000,true),LIVE(30000,false),JPEG(18000,false)
}
object SnapshotPolicy {
    const val MAX_BYTES=2*1024*1024
    @JvmStatic fun endpoint(raw:String,media:String):String? = runCatching {
        require(raw.length in 1..512 && raw.all{it.code in 33..126})
        val a=URI(raw);val b=URI(media)
        fun port(u:URI)=if(u.port==-1)if(u.scheme=="https")443 else 80 else u.port
        require(a.scheme in setOf("http","https")&&a.scheme==b.scheme&&a.host!=null&&a.host==b.host&&port(a)==port(b))
        require(a.rawUserInfo==null&&a.rawFragment==null&&a.rawAuthority==a.host+(if(a.port==-1)"" else ":"+a.port))
        require(a.rawPath?.startsWith("/")==true&&a.rawPath.length>=2)
        a.toASCIIString()
    }.getOrNull()
    @JvmStatic fun jpeg(bytes:ByteArray):Boolean = bytes.size in 6..MAX_BYTES && bytes[0]==(-1).toByte() && bytes[1]==(-40).toByte() && bytes[bytes.lastIndex-1]==(-1).toByte() && bytes.last()==(-39).toByte()
    @JvmStatic fun dimensions(width:Int,height:Int):Boolean = width in 1..8192 && height in 1..8192 && width.toLong()*height<=16_000_000L
}
