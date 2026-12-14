package myicsee.core

fun main(){
    fun packet(seq:Int,ts:Long,pt:Int=8,ssrc:Int=7,vararg payload:Int):ByteArray = byteArrayOf(
        0x80.toByte(),pt.toByte(),(seq ushr 8).toByte(),seq.toByte(),(ts ushr 24).toByte(),(ts ushr 16).toByte(),(ts ushr 8).toByte(),ts.toByte(),0,0,0,ssrc.toByte())+ByteArray(payload.size){payload[it].toByte()}
    check(G711LiveAudio.decodeMuLaw(0xff.toByte())==0.toShort())
    check(G711LiveAudio.decodeMuLaw(0x7f.toByte())==0.toShort())
    check(G711LiveAudio.decodeMuLaw(0x80.toByte())==32124.toShort())
    check(G711LiveAudio.decodeMuLaw(0.toByte())==(-32124).toShort())
    val a=G711RtpDecoder(8,"PCMA",7L)
    val first=a.accept(packet(65535,0xffffffffL,8,7,0xd5))!!
    check(first.samples.contentEquals(shortArrayOf(8)) && first.ptsUs==0L)
    val second=a.accept(packet(0,0L,8,7,0x55))!!
    check(second.ptsUs==125L && second.samples.single()==(-8).toShort())
    check(a.accept(packet(0,0L,8,7,0x55))==null)
    check(a.accept(packet(1,1L,8,8,0xd5))==null)
    check(a.accept(packet(1,1L,0,7,0xd5))==null)
    val gap=a.accept(packet(2,2L,8,7,0xd5))!!
    check(gap.lostPackets==1 && gap.ptsUs==375L)
    check(a.accept(packet(3,2L,8,7,0xd5))==null)
    val mu=G711RtpDecoder(0,"PCMU",null)
    check(mu.accept(packet(1,0,0,9,0x80))!!.samples.single()==32124.toShort())
    check(mu.accept(packet(2,1,0,10,0x80))==null)
    val padded=packet(2,1,0,9,0xff,0,2).apply{this[0]=0xa0.toByte()}
    check(mu.accept(padded)!!.samples.contentEquals(shortArrayOf(0)))
    check(mu.accept(packet(3,2,0,9))==null)
    println("G711 live RTP fixtures passed")
}
