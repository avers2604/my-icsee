package myicsee.core

import kotlin.random.Random

/** Offline deterministic mutation suite; no sockets, decoders or real camera data. */
fun main() {
    val random = Random(1206)
    val seedRtp = byteArrayOf(128.toByte(), 224.toByte(), 0, 1, 0, 0, 0, 2, 0, 0, 0, 7, 38, 1, 5)
    val seedSr = ByteArray(28).apply { this[0]=128.toByte(); this[1]=200.toByte(); this[3]=6; this[7]=7 }
    fun mutate(seed:ByteArray):ByteArray = when(random.nextInt(4)) {
        0 -> seed.copyOf(random.nextInt(seed.size+1))
        1 -> seed.copyOf().apply { repeat(random.nextInt(1,5)){this[random.nextInt(size)]=random.nextInt(256).toByte()} }
        2 -> seed + random.nextBytes(random.nextInt(0,65))
        else -> random.nextBytes(random.nextInt(0,257))
    }
    fun verifyUnit(unit:HevcAccessUnit?) {
        if(unit==null)return
        check(unit.timestamp in 0..0xffffffffL)
        check(unit.nals.size in 1..256)
        check(unit.nals.sumOf{it.size.toLong()+4}<=HevcRtpAssembler.LIMIT)
        check(unit.nals.all{it.size>=3 && (it[0].toInt() and 129)==0 && (it[1].toInt() and 248)==0 && (it[1].toInt() and 7)!=0 && ((it[0].toInt() ushr 1) and 63)<=40})
    }
    checkNotNull(HevcRtpPacket.parse(seedRtp,96,7L))
    checkNotNull(RtcpSenderReport.parse(seedSr,7L))
    repeat(3000){
        val raw=mutate(seedRtp)
        val original=raw.copyOf()
        val parsed=HevcRtpPacket.parse(raw,96,7L)
        check(raw.contentEquals(original))
        if(parsed!=null){
            check(parsed.sequence in 0..65535 && parsed.timestamp in 0..0xffffffffL)
            check(parsed.payload.size in 2..raw.size-12)
            verifyUnit(HevcRtpAssembler().accept(parsed))
        }
        check(HevcRtpPacket.parse(raw,128,7L)==null)
        val sr=mutate(seedSr)
        val before=sr.copyOf()
        val report=RtcpSenderReport.parse(sr,7L)
        check(sr.contentEquals(before))
        if(report!=null){
            check(report.ssrc==7L && report.seconds in 0..0xffffffffL && report.fraction in 0..0xffffffffL && report.rtp in 0..0xffffffffL)
            check(RtcpAvClock.audioMinusVideoUs(report,report,report.rtp,report.rtp)==0L)
        }
        check(RtcpSenderReport.parse(sr,-1)==null)
    }
    val assembler=HevcRtpAssembler()
    repeat(3000){i->
        val payload=random.nextBytes(random.nextInt(3,257))
        payload[0]=(listOf(1,19,32,48,49)[random.nextInt(5)]*2).toByte()
        payload[1]=1
        verifyUnit(assembler.accept(HevcRtpPacket((65520+i) and 65535,(i/4).toLong(),i%4==3,payload)))
    }
    // Explicit recovery after an unfinished fragment and a sequence gap.
    val recovery=HevcRtpAssembler()
    check(recovery.accept(HevcRtpPacket(65535,1,false,byteArrayOf(98,1,147.toByte(),8)))==null)
    check(recovery.accept(HevcRtpPacket(1,1,true,byteArrayOf(98,1,83,9)))==null)
    val restored=checkNotNull(recovery.accept(HevcRtpPacket(2,2,true,byteArrayOf(38,1,5))))
    check(restored.discontinuity)
    verifyUnit(restored)
    check(HevcRtpPacket.parse(ByteArray(65536),96,7L)==null)
    check(RtcpSenderReport.parse(ByteArray(65536),7L)==null)
    println("RTP/RTCP mutation suite: 6000 framing cases + 3000 assembler inputs passed (seed 1206)")
}
