package myicsee.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.Locale

sealed class RtspWire {
    class Response(val status: Int, val cseq: Int, val headers: Map<String,String>, val body: ByteArray): RtspWire() {
        fun accepts(expected: Int) = status == 200 && expected > 0 && cseq == expected
    }
    class Packet(val channel: Int, val bytes: ByteArray): RtspWire()
}

/** RTSP/1.0 response and interleaved RTP/RTCP framing. Owner closes socket on ANY error. */
class RtspWireReader(private val input: InputStream, channels: Set<Int>) {
    private val allowed = channels.toSet().also { require(it.size <= 4 && it.all { c -> c in 0..255 }) }
    private fun bad(): Nothing = throw IOException("Invalid RTSP framing")
    private fun octet(): Int = input.read().also { if (it < 0) bad() }
    private fun exact(size: Int): ByteArray = ByteArray(size).also { out ->
        var offset=0
        while(offset < size){ val n=input.read(out,offset,size-offset); if(n<=0)bad(); offset+=n }
    }
    private fun line(first: Int = octet()): String {
        val out=ByteArrayOutputStream(); var ch=first
        while(ch != 13){ if(ch !in 32..126 || out.size()>=2048)bad(); out.write(ch); ch=octet() }
        if(octet()!=10)bad()
        return out.toString("US-ASCII")
    }
    fun read(): RtspWire? {
        val first=input.read(); if(first<0)return null
        if(first==36){ val channel=octet(); val size=(octet() shl 8) or octet(); if(channel !in allowed || size==0)bad(); return RtspWire.Packet(channel,exact(size)) }
        val status=Regex("RTSP/1\\.0 ([1-5][0-9]{2})(?: .*)?").matchEntire(line(first))?.groupValues?.get(1)?.toInt() ?: bad()
        val headers=linkedMapOf<String,String>(); var total=0
        while(true){
            val row=line(); total+=row.length+2; if(total>16384)bad(); if(row.isEmpty())break
            if(headers.size>=48)bad(); val colon=row.indexOf(':'); if(colon<=0)bad()
            val name=row.substring(0,colon).lowercase(Locale.ROOT)
            if(!name.matches(Regex("[a-z0-9-]+")) || headers.containsKey(name))bad()
            headers[name]=row.substring(colon+1).trim()
        }
        if("transfer-encoding" in headers || "content-encoding" in headers)bad()
        fun decimal(s:String):Int = s.takeIf{it.matches(Regex("[0-9]{1,10}"))}?.toIntOrNull() ?: bad()
        val cseq=decimal(headers["cseq"] ?: bad()); if(cseq<=0)bad()
        val size=headers["content-length"]?.let(::decimal) ?: 0; if(size !in 0..65536)bad()
        return RtspWire.Response(status,cseq,headers.toMap(),exact(size))
    }
}

class RtspTrack(val payload:Int,val codec:String,val clock:Int,val control:String)
class HevcTracks(val video:RtspTrack,val audio:RtspTrack?,val parameterSets:List<ByteArray> = emptyList())

/** Strict subset: one H265/90000 video, optional mono PCMA/PCMU, no DONL or foreign authority. */
object HevcSdp {
    private fun endpoint(s:String):URI? {
        if(s.length !in 1..1024 || s.any{it.code !in 33..126})return null
        val u=runCatching{URI(s)}.getOrNull() ?: return null
        val h=u.host ?: return null
        val parts=h.split('.').map{it.toIntOrNull() ?: return null}
        if(parts.size!=4 || parts.any{it !in 0..255} || parts.joinToString(".")!=h)return null
        if(!(parts[0]==10 || parts[0]==172 && parts[1] in 16..31 || parts[0]==192 && parts[1]==168))return null
        if(u.scheme!="rtsp" || u.rawUserInfo!=null || u.rawFragment!=null || u.rawQuery!=null || (u.port!=-1 && u.port !in 1..65535))return null
        if(u.rawAuthority != h+(if(u.port==-1) "" else ":"+u.port))return null
        val path=u.rawPath ?: return null
        if(!path.startsWith('/') || path.startsWith("//") || '%' in path || u.normalize().rawPath!=path)return null
        return u
    }
    private fun port(u:URI)=if(u.port==-1)554 else u.port
    private fun same(a:URI,b:URI)=a.host==b.host && port(a)==port(b)
    private fun control(origin:URI,base:URI,s:String):String? {
        if(s.isEmpty() || s.any{it.code !in 33..126} || s.startsWith("//") || s.split('/').any{it==".." || it=="."})return null
        val relative=runCatching{URI(s)}.getOrNull() ?: return null
        val result=endpoint(base.resolve(relative).toString()) ?: return null
        return result.toString().takeIf{same(origin,result)}
    }
    fun parse(origin:String,contentBase:String?,bytes:ByteArray):HevcTracks? {
        val root=endpoint(origin) ?: return null
        val base=endpoint(contentBase ?: origin) ?: return null
        if(!same(root,base) || bytes.size !in 1..65536 || bytes.any{it.toInt() !in 32..126 && it!=13.toByte() && it!=10.toByte()})return null
        val rows=bytes.toString(Charsets.US_ASCII).split('\n').map{it.removeSuffix("\r")}
        if(rows.size>256 || rows.firstOrNull()!="v=0" || rows.any{it.length>2048 || '\r' in it})return null
        val media=mutableListOf<MutableList<String>>()
        for(row in rows){ if(row.startsWith("m=")){if(media.size>=4)return null;media.add(mutableListOf(row))}else if(media.isNotEmpty())media.last().add(row) }
        var video:RtspTrack?=null;var audio:RtspTrack?=null
        val sets=linkedMapOf<Int,ByteArray>()
        for(section in media){
            val fields=section.first().removePrefix("m=").split(' ')
            if(fields.size!=4 || fields[2]!="RTP/AVP" || fields[1].toIntOrNull() !in 0..65535)return null
            val pt=fields[3].toIntOrNull()?.takeIf{it in 0..127} ?: return null
            val maps=section.filter{it.startsWith("a=rtpmap:")}; if(maps.size>1)return null
            val mapping=maps.singleOrNull()?.takeIf{it.startsWith("a=rtpmap:$pt ")}?.substringAfter(' ')
            if(maps.isNotEmpty() && mapping==null)return null
            val ctrl=section.filter{it.startsWith("a=control:")}.singleOrNull()?.substringAfter(':') ?: return null
            val url=control(root,base,ctrl) ?: return null
            when(fields[0]){
                "video"->{
                    if(video!=null || pt !in 96..127 || !mapping.equals("H265/90000",true))return null
                    val fmt=section.filter{it.startsWith("a=fmtp:")}; if(fmt.size>1)return null
                    if(fmt.isNotEmpty()){
                        val prefix="a=fmtp:$pt ";if(!fmt[0].startsWith(prefix))return null
                        val seen=hashSetOf<String>()
                        for(param in fmt[0].removePrefix(prefix).split(';')){
                            val pair=param.trim().split('=',limit=2); if(pair.size!=2)return null
                            val key=pair[0].lowercase(Locale.ROOT); if(!seen.add(key))return null
                            when(key){
                                "sprop-max-don-diff"->if(pair[1]!="0")return null
                                "tx-mode"->if(pair[1]!="SRST")return null
                                "sprop-vps","sprop-sps","sprop-pps"->{
                                    val type=when(key){"sprop-vps"->32;"sprop-sps"->33;else->34}
                                    sets[type]=HevcConfig.sprop(pair[1],type) ?: return null
                                }
                                else->return null
                            }
                        }
                    }
                    video=RtspTrack(pt,"H265",90000,url)
                }
                "audio"->{
                    if(audio!=null || section.any{it.startsWith("a=fmtp:")})return null
                    val codec=when(mapping?.uppercase(Locale.ROOT) ?: when(pt){0->"PCMU/8000";8->"PCMA/8000";else->""}){"PCMA/8000","PCMA/8000/1"->"PCMA";"PCMU/8000","PCMU/8000/1"->"PCMU";else->return null}
                    if(pt<96 && !(pt==0 && codec=="PCMU" || pt==8 && codec=="PCMA"))return null
                    audio=RtspTrack(pt,codec,8000,url)
                }
                else->return null
            }
        }
        val v=video ?: return null
        if(audio?.control==v.control)return null
        val config=if(sets.isEmpty())emptyList() else (32..34).map{sets[it] ?: return null}
        if(config.isNotEmpty() && HevcConfig.fromNals(config)==null)return null
        return HevcTracks(v,audio,config)
    }
}

/** Per-source 90kHz relative clock; permits modest B-frame reordering, rejects jumps. */
class Rtp90kClock {
    private var anchor:Long?=null;private var high=0L
    fun ptsUs(raw:Long):Long? {
        if(raw !in 0..0xffffffffL)return null
        val previous=anchor ?: run{anchor=raw;return 0L}
        val delta=((raw-previous+0x80000000L) and 0xffffffffL)-0x80000000L
        if(delta !in -180000L..900000L || high+delta<0 || high>Long.MAX_VALUE/1000000L-900000L)return null
        val ticks=high+delta
        if(delta>0){high=ticks;anchor=raw}
        return ticks*1000000L/90000L
    }
}
