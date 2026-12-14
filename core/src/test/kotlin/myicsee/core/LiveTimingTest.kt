package myicsee.core

private fun sr(ssrc:Long,sec:Long,fraction:Long,rtp:Long):ByteArray {
    val a=ByteArray(28);a[0]=0x80.toByte();a[1]=200.toByte();a[3]=6
    fun put(i:Int,v:Long){repeat(4){a[i+it]=(v ushr (24-it*8)).toByte()}}
    put(4,ssrc);put(8,sec);put(12,fraction);put(16,rtp);return a
}
fun main(){
    val v=RtcpSenderReport.parse(sr(7,0xffffffffL,0x80000000L,0xfffffff0L),7)!!
    val a=RtcpSenderReport.parse(sr(9,0,0,8000),9)!!
    check(RtcpAvClock.audioMinusVideoUs(v,a,0x00002318L,8800)==500000L)
    check(RtcpAvClock.audioMinusVideoUs(v,a,0xfffffff0L,8000)==500000L)
    check(RtcpAvClock.audioMinusVideoUs(v,a,0x10000000L,8000)==null)
    check(RtcpSenderReport.parse(sr(8,1,0,1),7)==null)
    check(RtcpSenderReport.parse(sr(7,1,0,1).copyOf(27),7)==null)
    check(RtcpSenderReport.parse(sr(7,1,0,1)+sr(7,2,0,2),7)==null)
    check(RtcpSenderReport.parse(sr(7,1,0,1)+byteArrayOf(0x80.toByte(),201.toByte(),0,1,0,0,0,9),7)!=null)
    check(RtcpSenderReport.parse(sr(7,1,0,1).apply{this[0]=0x81.toByte()},7)==null)
    val keep=RtspKeepAlive(60,0)
    check(keep.action(14999)==KeepAliveAction.WAIT)
    check(keep.action(15000)==KeepAliveAction.SEND)
    keep.sent(15000)
    check(keep.action(17499)==KeepAliveAction.WAIT)
    check(keep.action(17500)==KeepAliveAction.EXPIRED)
    check(!keep.acknowledge(17500))
    val short=RtspKeepAlive(4,100)
    check(short.action(2100)==KeepAliveAction.SEND)
    short.sent(2100);check(short.acknowledge(2500))
    check(short.action(4099)==KeepAliveAction.WAIT)
    check(short.action(4100)==KeepAliveAction.SEND)
    check(RtspKeepAlive(1,0).action(1000)==KeepAliveAction.EXPIRED)
    println("Live RTCP timing and keepalive fixtures passed")
}
