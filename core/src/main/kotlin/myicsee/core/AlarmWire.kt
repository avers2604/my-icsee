package myicsee.core
import java.io.DataInputStream
import java.io.InputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Classic DVRIP alarm frames. Idle timeout before the first byte is safe; partial reads abort. */
object AlarmWire {
    const val SUBSCRIBE=1500
    const val SUBSCRIBE_REPLY=1501
    const val EVENT=1504
    const val HEARTBEAT=1006
    const val HEARTBEAT_REPLY=1007
    data class Frame(val id:Int,val sequence:Int,val body:ByteArray)
    @JvmStatic fun read(input:InputStream,sid:Int):Frame? {
        require(sid!=0)
        val stream=DataInputStream(input)
        val first=try{stream.read()}catch(e:SocketTimeoutException){return null}
        if(first!=255)throw IOException("Alarm frame magic or EOF")
        val header=ByteArray(20);header[0]=first.toByte();stream.readFully(header,1,19)
        val b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);b.get()
        if((b.get().toInt() and 255) !in 0..1||b.short.toInt()!=0||b.int!=sid)throw IOException("Alarm session header")
        val sequence=b.int
        if(b.short.toInt()!=0)throw IOException("Alarm flags")
        val id=b.short.toInt() and 65535;val length=b.int
        if(id !in setOf(SUBSCRIBE_REPLY,EVENT,HEARTBEAT_REPLY)||length !in 2..32768)throw IOException("Alarm frame bounds")
        val body=ByteArray(length);stream.readFully(body)
        return Frame(id,sequence,body)
    }
}
