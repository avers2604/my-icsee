package myicsee.core

object G711LiveAudio {
    fun decodeMuLaw(value:Byte):Short {
        val u=(value.toInt() and 255) xor 255
        val magnitude=(((u and 15) shl 3)+132 shl ((u ushr 4) and 7))-132
        return (if(u and 128!=0)-magnitude else magnitude).toShort()
    }
}
class G711AudioFrame(val samples:ShortArray,val ptsUs:Long,val lostPackets:Int)

/** Mono 8 kHz RTP, independent clock; drops late/foreign packets rather than queuing them. */
class G711RtpDecoder(private val payloadType:Int,private val codec:String,expectedSsrc:Long?){
    init {require(codec in setOf("PCMA","PCMU") && (payloadType in 96..127 || payloadType==8 && codec=="PCMA" || payloadType==0 && codec=="PCMU"));require(expectedSsrc==null || expectedSsrc in 0..0xffffffffL)}
    private var ssrc=expectedSsrc;private var sequence:Int?=null;private var timestamp:Long?=null
    private var ticks=0L;private var previousSamples=0
    val sourceSsrc get()=ssrc
    val lastRtpTimestamp get()=timestamp
    fun accept(raw:ByteArray):G711AudioFrame? {
        if(raw.size !in 13..65535)return null
        fun u(i:Int)=raw[i].toInt() and 255
        fun u32(i:Int)=(0..3).fold(0L){n,j->(n shl 8) or u(i+j).toLong()}
        if(u(0) ushr 6!=2 || u(1) and 127!=payloadType)return null
        val observed=u32(8);if(ssrc!=null && ssrc!=observed)return null
        var start=12+4*(u(0) and 15);if(start>raw.size)return null
        if(u(0) and 16!=0){if(start+4>raw.size)return null;start+=4+4*((u(start+2) shl 8) or u(start+3))}
        val padding=if(u(0) and 32!=0)u(raw.lastIndex) else 0
        if(u(0) and 32!=0 && padding==0)return null
        val end=raw.size-padding;val size=end-start
        if(size !in 1..1600)return null
        val seq=(u(2) shl 8) or u(3);val ts=u32(4)
        val distance=sequence?.let{(seq-it) and 65535} ?: 1
        if(distance !in 1..32767)return null
        val delta=timestamp?.let{(ts-it) and 0xffffffffL} ?: 0L
        if(timestamp!=null && (delta<previousSamples || delta>80000L))return null
        if(ticks>Long.MAX_VALUE/125-80000L)return null
        ticks+=delta;sequence=seq;timestamp=ts;ssrc=observed;previousSamples=size
        val samples=ShortArray(size){i->if(codec=="PCMA")G711ArchiveAudio.decode(raw[start+i]) else G711LiveAudio.decodeMuLaw(raw[start+i])}
        return G711AudioFrame(samples,ticks*125L,distance-1)
    }
}
