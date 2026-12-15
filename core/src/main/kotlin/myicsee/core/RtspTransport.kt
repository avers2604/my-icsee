package myicsee.core

import java.net.URI
import java.util.Locale

class RtspTrack(val payload:Int,val codec:String,val clock:Int,val control:String)
class HevcTracks(val video:RtspTrack,val audio:RtspTrack?,val parameterSets:List<ByteArray> = emptyList())

/** Strict subset: one H265/90000 video, optional mono PCMA/PCMU, no DONL or foreign authority. */
object HevcSdp {
    private fun control(origin:URI,base:URI,s:String):String? {
        if(s.isEmpty() || s.any{it.code !in 33..126} || s.startsWith("//") || s.split('/').any{it==".." || it=="."})return null
        val relative=runCatching{URI(s)}.getOrNull() ?: return null
        val result=RtspEndpoint.parse(base.resolve(relative).toString()) ?: return null
        return result.toString().takeIf{RtspEndpoint.samePeer(origin,result)}
    }
    fun parse(origin:String,contentBase:String?,bytes:ByteArray):HevcTracks? {
        val root=RtspEndpoint.parse(origin) ?: return null
        val base=RtspEndpoint.parse(contentBase ?: origin) ?: return null
        if(!RtspEndpoint.samePeer(root,base) || bytes.size !in 1..65536 || bytes.any{it.toInt() !in 32..126 && it!=13.toByte() && it!=10.toByte()})return null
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
        if(audio?.let { RtspEndpoint.sameResource(URI(it.control), URI(v.control)) } == true)return null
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
