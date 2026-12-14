package myicsee.core

import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URI
import java.util.Base64
import kotlin.random.Random

/** Synthetic framing, SDP and parameter-set mutations, with bounded in-memory input. */
fun main(){
    val random=Random(1208)
    val origin="rtsp://192.168.1.20:554/live/"
    val sdp="v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=control:track1\r\nm=audio 0 RTP/AVP 8\r\na=control:track2\r\n".toByteArray()
    val response="RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Type: application/sdp\r\nContent-Length: ${sdp.size}\r\n\r\n".toByteArray()+sdp
    val packet=byteArrayOf(36,0,0,3,1,2,3)
    val sets=listOf("QAEMAf//AWAAAAMAkAAAAwAAAwA8lZgJ","QgEBAWAAAAMAkAAAAwAAAwA8oAoIDxZZWaSTK8BaAgAAAwACAAADAAIQ","RAHBcrRiQA==").map{Base64.getDecoder().decode(it)}
    val annex=sets.fold(byteArrayOf()){all,n->all+byteArrayOf(0,0,0,1)+n}
    fun mutate(seed:ByteArray):ByteArray=when(random.nextInt(4)){
        0->seed.copyOf(random.nextInt(seed.size+1))
        1->seed.copyOf().apply{repeat(random.nextInt(1,5)){this[random.nextInt(size)]=random.nextInt(256).toByte()}}
        2->seed+random.nextBytes(random.nextInt(0,65))
        else->random.nextBytes(random.nextInt(0,257))
    }
    fun reader(raw:ByteArray)=RtspWireReader(object:ByteArrayInputStream(raw){
        override fun read(b:ByteArray,off:Int,len:Int):Int=super.read(b,off,minOf(len,3))
    },setOf(0,1))
    val baseline=reader(response+packet)
    check((baseline.read() as RtspWire.Response).body.contentEquals(sdp))
    check((baseline.read() as RtspWire.Packet).bytes.contentEquals(byteArrayOf(1,2,3)))
    check(baseline.read()==null)
    checkNotNull(HevcSdp.parse(origin,null,sdp))
    check(HevcConfig.fromAnnexB(annex)?.width==320)
    repeat(3000){i->
        val raw=mutate(if(i%2==0)response else packet)
        val before=raw.copyOf()
        val wire=try{reader(raw).read()}catch(_:IOException){null}
        when(wire){
            is RtspWire.Response->{
                check(wire.status in 100..599 && wire.cseq>0 && wire.headers.size<=48 && wire.body.size<=65536)
                check((wire.headers["content-length"]?.toIntOrNull() ?: 0) == wire.body.size)
                check("transfer-encoding" !in wire.headers && "content-encoding" !in wire.headers)
            }
            is RtspWire.Packet->check(wire.channel in 0..1 && wire.bytes.size in 1..65535)
            null->Unit
        }
        check(raw.contentEquals(before))
        val tracks=HevcSdp.parse(origin,null,mutate(sdp))
        if(tracks!=null){
            check(tracks.video.codec=="H265" && tracks.video.clock==90000 && tracks.video.payload in 96..127)
            for(track in listOfNotNull(tracks.video,tracks.audio)){
                val uri=URI(track.control)
                check(uri.host=="192.168.1.20" && uri.scheme=="rtsp" && uri.port in listOf(-1,554))
                check(uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null && '%' !in uri.rawPath)
                check(uri.rawPath==uri.normalize().rawPath)
            }
        }
        val config=HevcConfig.fromAnnexB(mutate(annex))
        if(config!=null){
            check(config.width in 8..config.codedWidth && config.height in 8..config.codedHeight)
            check(config.codedWidth in 8..8192 && config.codedHeight in 8..8192)
            check(config.profile in 1..2 && config.bitDepth in listOf(8,10))
            check(config.bitDepth!=10 || config.profile==2)
        }
    }
    check(HevcSdp.parse(origin,null,ByteArray(65537))==null)
    check(HevcConfig.fromAnnexB(ByteArray(196621))==null)
    println("RTSP/SDP/HEVC configuration: 9000 deterministic mutations passed (seed 1208)")
}
