package myicsee.core

import java.io.DataInputStream
import java.io.InputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.LocalDateTime

/** Dedicated classic DVRIP archive transport; binary media is never parsed as JSON. */
object ArchivePlaybackWire {
    const val CLAIM=1424
    const val CLAIM_REPLY=1425
    const val CONTROL=1420
    const val CONTROL_REPLY=1421
    const val MEDIA=1422
    const val END=1423
    const val MAX_MEDIA=2*1024*1024
    const val MAX_CONTROL=32768
    const val MAX_TOTAL=64L*1024*1024
    data class Frame(val id:Int,val sequence:Int,val payload:ByteArray)
    @JvmStatic fun read(input:InputStream,sid:Int):Frame {
        require(sid!=0)
        val stream=DataInputStream(input)
        val header=ByteArray(20);stream.readFully(header)
        val b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val magic=b.get().toInt() and 255;val type=b.get().toInt() and 255
        if(magic!=255||type !in 0..1||b.short.toInt()!=0||b.int!=sid)throw IOException("Archive frame header")
        val sequence=b.int
        if(b.short.toInt()!=0)throw IOException("Archive frame flags")
        val id=b.short.toInt() and 65535;val length=b.int
        if(id !in setOf(CLAIM_REPLY,CONTROL_REPLY,MEDIA,END)||length<0||length>(if(id==MEDIA)MAX_MEDIA else MAX_CONTROL))throw IOException("Archive frame size or message")
        val body=ByteArray(length);stream.readFully(body)
        return Frame(id,sequence,body)
    }
    @JvmStatic fun command(sid:Int,seq:Int,id:Int,json:String):ByteArray {
        require(sid!=0&&seq in 1..4&&id in setOf(CLAIM,CONTROL))
        val body=(json+"\n\u0000").toByteArray(Charsets.UTF_8)
        require(body.size in 4..MAX_CONTROL&&json.startsWith("{")&&json.endsWith("}"))
        return ByteBuffer.allocate(20+body.size).order(ByteOrder.LITTLE_ENDIAN).put(255.toByte()).put(1).putShort(0).putInt(sid).putInt(seq).putShort(0).putShort(id.toShort()).putInt(body.size).put(body).array()
    }
    @JvmStatic fun validInterval(name:String,channel:Int,begin:LocalDateTime,end:LocalDateTime,from:LocalDateTime,until:LocalDateTime):Boolean =
        name.isNotBlank()&&name.length<=4096&&name.none{it.isISOControl()}&&".." !in name.replace('\\','/').split('/')&&channel in 0..63&&
        end>begin&&Duration.between(begin,end).seconds<=172800&&from>=begin&&until<=end&&until>from&&Duration.between(from,until)<=Duration.ofSeconds(60)
}
