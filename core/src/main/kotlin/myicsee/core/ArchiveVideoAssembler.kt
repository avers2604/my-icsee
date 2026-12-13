package myicsee.core

/** Adapted from Icsee-android RecordingVideoAssembler (MIT). One XM wrapper is one picture. */
class ArchiveVideoAssembler {
    private var format: Triple<String,Int,Int>? = null
    private val parameters = linkedMapOf<Int,ByteArray>()
    private var configuration = emptyList<ByteArray>()
    private var started = false
    private var droppingRasl = false
    fun assemble(unit: XmArchiveUnit.Video): ArchiveVideoSample? {
        require(unit.codec in setOf("video/avc","video/hevc") && unit.width in 8..8192 && unit.height in 8..8192 && unit.fps in 1..31)
        val next = Triple(unit.codec,unit.width,unit.height)
        val formatChanged = next != format
        if(formatChanged){format=next;parameters.clear();configuration=emptyList();started=false;droppingRasl=false}
        val avc = unit.codec == "video/avc"
        val needed = if(avc) listOf(7,8) else listOf(32,33,34)
        val nals = splitNals(unit.bytes)
        fun type(n:ByteArray):Int {
            if(!avc) require(n.size>=2 && (n[1].toInt() and 7)!=0){"Invalid HEVC header"}
            return if(avc) n[0].toInt() and 31 else (n[0].toInt() ushr 1) and 63
        }
        for(n in nals){val t=type(n);if(t in needed){
            require(n.size<=65536){"Parameter set limit"}
            if(parameters[t]?.contentEquals(n)==false){started=false;droppingRasl=false}
            parameters[t]=n
        }}
        if(!parameters.keys.containsAll(needed))return null
        val video=nals.filter{if(avc)type(it) in 1..5 else type(it) in 0..31}
        if(video.isEmpty())return null
        val first=type(video.first())
        val key=if(avc)first==5 else first in 16..21
        if(!started&&!key)return null
        if(!avc&&droppingRasl&&first in 8..9)return null
        if(!avc&&key)droppingRasl=first !in 19..20
        else if(first !in 6..9)droppingRasl=false
        val nextConfig=needed.map{parameters.getValue(it)}
        val changed=configuration.size!=nextConfig.size||configuration.zip(nextConfig).any{!it.first.contentEquals(it.second)}
        configuration=nextConfig
        started=true
        val clean=nals.filter{if(avc)type(it) in 1..12 else type(it) in 0..40}
        val total=clean.sumOf{it.size.toLong()+4}
        require(total<=XmArchiveDemuxer.MAX_UNIT_BYTES){"Picture limit"}
        val out=java.io.ByteArrayOutputStream(total.toInt())
        clean.forEach{out.write(prefix);out.write(it)}
        return ArchiveVideoSample(out.toByteArray(),unit.codec,unit.width,unit.height,unit.fps,unit.cameraTime,configuration.map{prefix+it},key,changed)
    }
    companion object {
        private val prefix=byteArrayOf(0,0,0,1)
        fun splitNals(bytes:ByteArray):List<ByteArray>{
            require(bytes.size in 4..XmArchiveDemuxer.MAX_UNIT_BYTES)
            val result=mutableListOf<ByteArray>();var start=-1;var i=0
            fun add(end:Int){require(start>=0&&end>start&&result.size<4096){"Invalid Annex-B NAL"};val n=bytes.copyOfRange(start,end);require(n[0].toInt() and 128==0);result.add(n)}
            while(i+3<=bytes.size){
                val p=when{bytes[i]!=0.toByte()||bytes[i+1]!=0.toByte()->0;i+4<=bytes.size&&bytes[i+2]==0.toByte()&&bytes[i+3]==1.toByte()->4;bytes[i+2]==1.toByte()->3;else->0}
                if(p==0){i++;continue}
                if(start>=0)add(i) else require(i==0){"Unexpected Annex-B prefix"}
                start=i+p;i=start
            }
            add(bytes.size);return result
        }
    }
}
data class ArchiveVideoSample(val bytes:ByteArray,val codec:String,val width:Int,val height:Int,val fps:Int,val cameraTime:java.time.LocalDateTime?,val configuration:List<ByteArray>,val key:Boolean,val configurationChanged:Boolean)
