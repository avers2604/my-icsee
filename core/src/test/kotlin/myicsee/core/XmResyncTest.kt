package myicsee.core
import java.nio.ByteBuffer
import java.nio.ByteOrder
fun main(){
    val time=(26 shl 26) or (12 shl 22) or (13 shl 17)
    val key=ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN).put(byteArrayOf(0,0,1,0xfc.toByte(),2,25,80,45)).putInt(time).putInt(4).put(byteArrayOf(0,0,1,0x65)).array()
    val seen=mutableListOf<XmArchiveUnit>()
    val p=XmArchiveDemuxer(true){seen.add(it)}
    (byteArrayOf(9,8,7)+key).forEach{p.feed(byteArrayOf(it))};p.finish()
    check(seen.size==1 && p.discardedPrefixBytes==3L)
    val bad=key.copyOf().apply{this[5]=0}
    val q=XmArchiveDemuxer(true){}
    q.feed(bad+key);q.finish();check(q.discardedPrefixBytes==bad.size.toLong())
    check(runCatching{XmArchiveDemuxer(true){}.apply{feed(byteArrayOf(9,8));finish()}}.isFailure)
    check(runCatching{XmArchiveDemuxer(true){}.apply{repeat(5){feed(ByteArray(1024*1024){9})}}}.isFailure)
    check(runCatching{XmArchiveDemuxer {}.feed(byteArrayOf(9,8,7)+key)}.isFailure)
    check(runCatching{XmArchiveDemuxer(true){}.apply{feed(key+byteArrayOf(9,8,7,6,5,4,3,2));finish()}}.isFailure)
    println("XM resynchronization: 6 checks passed")
}
